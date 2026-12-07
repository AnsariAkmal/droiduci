/*
    DroidFish - An Android chess program.
    Copyright (C) 2014,2016  Peter Österlund, peterosterlund2@gmail.com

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
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.List;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.kalab.chess.enginesupport.ChessEngine;
import com.kalab.chess.enginesupport.ChessEngineResolver;

/** Engine imported from a different android app, resolved using the open exchange format. */
public class OpenExchangeEngine extends ExternalEngine {

    public OpenExchangeEngine(String engine, String workDir, Report report) {
        super(engine, workDir, report);
    }

    @Override
    protected String copyFile(File from, File exeDir) throws IOException {
        new File(internalSFPath()).delete();
        ChessEngineResolver resolver = new ChessEngineResolver(context);
        List<ChessEngine> engines = resolver.resolveEngines();
        for (ChessEngine engine : engines) {
            if (EngineUtil.openExchangeFileName(engine).equals(from.getName())) {
                File target = new File(exeDir, engine.getFileName());
                String pkgStamp = getOexPackageStamp(engine);
                File metaFile = new File(context.getFilesDir(), "oex_engine.meta");
                if (pkgStamp != null && isCachedBinaryValid(target, metaFile, pkgStamp)) {
                    return target.getAbsolutePath();
                }
                File engineFile = engine.copyToFiles(context.getContentResolver(), exeDir);
                if (pkgStamp != null) {
                    writeCacheMeta(metaFile, pkgStamp + "|" + engineFile.length());
                }
                return engineFile.getAbsolutePath();
            }
        }
        throw new IOException("Engine not found");
    }

    private String getOexPackageStamp(ChessEngine engine) {
        String pkg = engine.getPackageName();
        String file = engine.getFileName();
        if (pkg == null || file == null)
            return null;
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(pkg, 0);
            return pkg + "|" + file + "|" + pi.lastUpdateTime + "|" + pi.versionCode;
        } catch (PackageManager.NameNotFoundException ignore) {
            return null;
        }
    }

    private static boolean isCachedBinaryValid(File target, File metaFile, String pkgStamp) {
        if (!target.exists() || target.length() <= 0 || !metaFile.exists())
            return false;
        try (BufferedReader br = new BufferedReader(new FileReader(metaFile), 256)) {
            String line = br.readLine();
            return (pkgStamp + "|" + target.length()).equals(line);
        } catch (IOException ignore) {
            return false;
        }
    }

    private static void writeCacheMeta(File metaFile, String value) {
        try (FileWriter fw = new FileWriter(metaFile, false)) {
            fw.write(value);
        } catch (IOException ignore) {
        }
    }
}
