/*
    DroidFish - An Android chess program.
    Copyright (C) 2011-2014  Peter Österlund, peterosterlund2@gmail.com

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package org.petero.droidfish.engine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

import org.petero.droidfish.DroidFishApp;
import org.petero.droidfish.EngineOptions;
import org.petero.droidfish.R;
import android.app.ActivityManager;
import android.content.Context;

/** Engine running as a process started from an external resource. */
public class ExternalEngine extends UCIEngineBase {
    protected final Context context;

    private File engineFileName;
    private File engineWorkDir;
    private final Report report;
    private Process engineProc;
    private Thread startupThread;
    private Thread exitThread;
    private Thread stdInThread;
    private Thread stdErrThread;
    private final LocalPipe inLines;
    private boolean startedOk;
    private boolean isRunning;
    private volatile int enginePid = -1;

    public ExternalEngine(String engine, String workDir, Report report) {
        context = DroidFishApp.getContext();
        this.report = report;
        engineFileName = new File(engine);
        engineWorkDir = new File(workDir);
        engineProc = null;
        startupThread = null;
        exitThread = null;
        stdInThread = null;
        stdErrThread = null;
        inLines = new LocalPipe();
        startedOk = false;
        isRunning = false;
    }

    protected String internalSFPath() {
        return context.getFilesDir().getAbsolutePath() + "/internal_sf";
    }

    @Override
    protected void startProcess() {
        try {
            File exeDir = new File(context.getFilesDir(), "engine");
            exeDir.mkdir();
            String exePath = copyFile(engineFileName, exeDir);
            chmod(exePath);
            cleanUpExeDir(exeDir, exePath);
            ProcessBuilder pb = new ProcessBuilder(exePath);
            if (engineWorkDir.canRead() && engineWorkDir.isDirectory())
                pb.directory(engineWorkDir);
            synchronized (EngineUtil.nativeLock) {
                engineProc = pb.start();
            }
            reNice();

            startupThread = new Thread(() -> {
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException e) {
                    return;
                }
                if (startedOk && isRunning && !isUCI)
                    report.reportError(context.getString(R.string.uci_protocol_error));
            });
            startupThread.start();

            exitThread = new Thread(() -> {
                try {
                    Process ep = engineProc;
                    if (ep != null)
                        ep.waitFor();
                    isRunning = false;
                    if (!startedOk)
                        report.reportError(context.getString(R.string.failed_to_start_engine));
                    else {
                        report.reportError(context.getString(R.string.engine_terminated));
                    }
                } catch (InterruptedException ignore) {
                }
            });
            exitThread.start();

            // Start a thread to read stdin
            stdInThread = new Thread(() -> {
                Process ep = engineProc;
                if (ep == null)
                    return;
                InputStream is = ep.getInputStream();
                InputStreamReader isr = new InputStreamReader(is, StandardCharsets.UTF_8);
                BufferedReader br = new BufferedReader(isr, 8192);
                String line;
                try {
                    boolean first = true;
                    while ((line = br.readLine()) != null) {
                        if (Thread.currentThread().isInterrupted())
                            return;
                        synchronized (inLines) {
                            inLines.addLine(line);
                            if (first) {
                                startedOk = true;
                                isRunning = true;
                                first = false;
                            }
                        }
                    }
                } catch (IOException ignore) {
                }
                inLines.close();
            });
            stdInThread.start();

            // Start a thread to ignore stderr
            stdErrThread = new Thread(() -> {
                byte[] buffer = new byte[128];
                while (true) {
                    Process ep = engineProc;
                    if ((ep == null) || Thread.currentThread().isInterrupted())
                        return;
                    try {
                        int len = ep.getErrorStream().read(buffer, 0, buffer.length);
                        if (len < 0)
                            break;
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            stdErrThread.start();
        } catch (IOException | SecurityException ex) {
            report.reportError(ex.getMessage());
        }
    }

    /** Lower engine process priority to nice 10 while recording pid for cgroup checks. */
    private void reNice() {
        try {
            int pid;
            try {
                java.lang.reflect.Field f = engineProc.getClass().getDeclaredField("pid");
                f.setAccessible(true);
                pid = f.getInt(engineProc);
            } catch (ReflectiveOperationException | SecurityException e) {
                pid = ((Long) Process.class.getMethod("pid").invoke(engineProc)).intValue();
            }
            enginePid = pid;
            EngineUtil.reNice(pid, 10);
        } catch (Throwable ignore) {
        }
    }

    private static String readCgroupPath(String procName) {
        String cpusetPath = null;
        String unifiedPath = null;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/" + procName + "/cgroup"), 512)) {
            String line;
            while ((line = br.readLine()) != null) {
                int cpusetIdx = line.indexOf(":cpuset:");
                if (cpusetIdx >= 0) {
                    cpusetPath = line.substring(cpusetIdx + 8);
                } else if (line.startsWith("0::")) {
                    unifiedPath = line.substring(3);
                }
            }
        } catch (IOException ignore) {
        }
        if (cpusetPath != null && !cpusetPath.isEmpty() && !"/".equals(cpusetPath))
            return cpusetPath;
        return unifiedPath;
    }

    /** True if engine process is trapped in a background cgroup while app is in foreground. */
    @Override
    public boolean isThrottledInBackground() {
        int pid = enginePid;
        if (pid <= 0)
            return false;
        String selfPath = readCgroupPath("self");
        if (selfPath == null || !(selfPath.startsWith("/top-app") || selfPath.startsWith("/foreground")))
            return false;
        String engPath = readCgroupPath(Integer.toString(pid));
        return engPath != null && (engPath.startsWith("/background") ||
                engPath.startsWith("/restricted") || engPath.startsWith("/system-background"));
    }

    /** Remove all files except exePath from exeDir. */
    private void cleanUpExeDir(File exeDir, String exePath) {
        try {
            exePath = new File(exePath).getCanonicalPath();
            File[] files = exeDir.listFiles();
            if (files == null)
                return;
            for (File f : files) {
                if (!f.getCanonicalPath().equals(exePath) && !keepExeDirFile(f))
                    f.delete();
            }
        } catch (IOException ignore) {
        }
    }

    private boolean keepExeDirFile(File f) {
        return false;
    }

    private int hashMB = -1;
    private String gaviotaTbPath = "";
    private String syzygyPath = "";
    private boolean optionsInitialized = false;

    @Override
    public void initOptions(EngineOptions engineOptions) {
        super.initOptions(engineOptions);
        hashMB = getHashMB(engineOptions);
        setOption("Hash", hashMB);
        syzygyPath = engineOptions.getEngineRtbPath(false);
        setOption("SyzygyPath", syzygyPath);
        gaviotaTbPath = engineOptions.getEngineGtbPath(false);
        setOption("GaviotaTbPath", gaviotaTbPath);
        optionsInitialized = true;
    }

    @Override
    protected File getOptionsFile() {
        return new File(engineFileName.getAbsolutePath() + ".ini");
    }

    private static volatile int cachedSafeHashMB = -1;

    /** Reduce too large hash sizes using a cached power-of-two RAM ceiling (25% total / 50% avail RAM or JVM heap). */
    private static int getHashMB(EngineOptions engineOptions) {
        int hashMB = engineOptions.hashMB;
        if (hashMB > 16 && !engineOptions.unSafeHash) {
            int maxMemMB = cachedSafeHashMB;
            if (maxMemMB < 0) {
                long cap = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
                Context ctx = DroidFishApp.getContext();
                if (ctx != null) {
                    ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                    if (am != null && !am.isLowRamDevice()) {
                        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                        am.getMemoryInfo(mi);
                        long totalCap = mi.totalMem / (4L * 1024L * 1024L);
                        long availCap = mi.availMem / (2L * 1024L * 1024L);
                        long physCap = Math.min(totalCap, availCap);
                        if (physCap > cap)
                            cap = physCap;
                    }
                }
                int clamped = (int) Math.min(Math.max(cap, 16L), 1L << 30);
                maxMemMB = Math.max(16, Integer.highestOneBit(clamped));
                if (ctx != null)
                    cachedSafeHashMB = maxMemMB;
            }
            if (hashMB > maxMemMB)
                hashMB = maxMemMB;
        }
        return hashMB;
    }

    @Override
    public boolean optionsOk(EngineOptions engineOptions) {
        if (!optionsInitialized)
            return true;
        if (hashMB != getHashMB(engineOptions))
            return false;
        if (hasOption("gaviotatbpath") && !gaviotaTbPath.equals(engineOptions.getEngineGtbPath(false)))
            return false;
        if (hasOption("syzygypath") && !syzygyPath.equals(engineOptions.getEngineRtbPath(false)))
            return false;
        return true;
    }

    @Override
    public String readLineFromEngine(int timeoutMillis) {
        String ret = inLines.readLine(timeoutMillis);
        if (ret == null)
            return null;
        if (ret.length() > 0) {
//            System.out.printf("Engine -> GUI: %s\n", ret);
        }
        return ret;
    }

    // XXX Writes should be handled by separate thread.
    @Override
    public void writeLineToEngine(String data) {
//        System.out.printf("GUI -> Engine: %s\n", data);
        data += "\n";
        try {
            Process ep = engineProc;
            if (ep != null) {
                ep.getOutputStream().write(data.getBytes(StandardCharsets.UTF_8));
                ep.getOutputStream().flush();
            }
        } catch (IOException ignore) {
        }
    }

    @Override
    public void shutDown() {
        if (startupThread != null)
            startupThread.interrupt();
        if (exitThread != null)
            exitThread.interrupt();
        super.shutDown();
        if (engineProc != null) {
            for (int i = 0; i < 25; i++) {
                try {
                    engineProc.exitValue();
                    break;
                } catch (IllegalThreadStateException e) {
                    try { Thread.sleep(10); } catch (InterruptedException ignore) { }
                }
            }
            engineProc.destroy();
        }
        engineProc = null;
        enginePid = -1;
        if (stdInThread != null)
            stdInThread.interrupt();
        if (stdErrThread != null)
            stdErrThread.interrupt();
    }

    protected String copyFile(File from, File exeDir) throws IOException {
        File to = new File(exeDir, "engine.exe");
        new File(internalSFPath()).delete();
        if (to.exists() && (from.length() == to.length()) && (from.lastModified() == to.lastModified()))
            return to.getAbsolutePath();
        try (FileInputStream fis = new FileInputStream(from);
             FileChannel inFC = fis.getChannel();
             FileOutputStream fos = new FileOutputStream(to);
             FileChannel outFC = fos.getChannel()) {
            long cnt = outFC.transferFrom(inFC, 0, inFC.size());
            if (cnt < inFC.size())
                throw new IOException("File copy failed");
        } finally {
            to.setLastModified(from.lastModified());
        }
        return to.getAbsolutePath();
    }

    protected void chmod(String exePath) throws IOException {
        if (!EngineUtil.chmod(exePath))
            throw new IOException("chmod failed");
    }
}
