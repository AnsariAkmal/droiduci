/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.kalab.chess.enginesupport;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class ChessEngine {

    private static final String TAG = ChessEngine.class.getSimpleName();

    private String name;
    private String fileName;
    private String authority;
    private String packageName;
    private String nativeLibraryDir;
    private boolean extractNativeLibs;

    public ChessEngine(String name, String fileName, String authority, String packageName) {
        this(name, fileName, authority, packageName, null, true);
    }

    public ChessEngine(String name, String fileName, String authority, String packageName,
                       String nativeLibraryDir, boolean extractNativeLibs) {
        this.name = name;
        this.fileName = fileName;
        this.authority = authority;
        this.packageName = packageName;
        this.nativeLibraryDir = nativeLibraryDir;
        this.extractNativeLibs = extractNativeLibs;
    }

    public String getName() {
        return this.name;
    }

    public String getFileName() {
        return this.fileName;
    }

    public String getNativeLibraryDir() {
        return this.nativeLibraryDir;
    }

    public boolean isExtractNativeLibs() {
        return this.extractNativeLibs;
    }

    public File getNativeLibraryPath() {
        if (nativeLibraryDir == null || fileName == null)
            return null;
        return new File(nativeLibraryDir, fileName);
    }

    public boolean isDirectExecSupported() {
        if (!extractNativeLibs)
            return false;
        File lib = getNativeLibraryPath();
        return lib != null && lib.exists() && lib.canExecute();
    }
    }

    public Uri getUri() {
        return Uri.parse("content://" + authority + "/" + fileName);
    }

    public File copyToFiles(ContentResolver contentResolver, File destination)
            throws IOException {
        Uri uri = getUri();
        File output = new File(destination, uri.getPath().toString());
        copyUri(contentResolver, uri, output.getAbsolutePath());
        return output;
    }

    public void copyUri(final ContentResolver contentResolver,
            final Uri source, String targetFilePath) throws IOException {
        InputStream istream = contentResolver.openInputStream(source);
        if (istream == null)
            throw new IOException("Unable to open engine stream: " + source);
        copyFile(istream, targetFilePath);
    }

    private void copyFile(InputStream istream, String targetFilePath) throws IOException {
        new File(targetFilePath).delete();
        try (FileOutputStream fout = new FileOutputStream(targetFilePath)) {
            byte[] b = new byte[65536];
            int numBytes;
            while ((numBytes = istream.read(b)) != -1) {
                fout.write(b, 0, numBytes);
            }
        } finally {
            istream.close();
        }
    }

    public String getPackageName() {
        return packageName;
    }
}
