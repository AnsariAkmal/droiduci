package org.petero.droidfish.activities;

import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

public class ScanActivity extends AppCompatActivity {

    private static final int REQUEST_IMAGE_PICK = 1001;
    private static final int REQUEST_IMAGE_CAPTURE = 1002;
    private static final int MAX_DECODE_DIMENSION = 1280;
    private static final String STATE_CAMERA_URI = "camera_image_uri";
    private static final String STATE_AWAITING_RESULT = "awaiting_result";

    private Uri cameraImageUri;
    private boolean awaitingResult;
    private AlertDialog choiceDialog;
    private ProgressDialog progressDialog;
    private ScanTask scanTask;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (savedInstanceState != null) {
            cameraImageUri = savedInstanceState.getParcelable(STATE_CAMERA_URI);
            awaitingResult = savedInstanceState.getBoolean(STATE_AWAITING_RESULT, false);
        }

        if (!awaitingResult) {
            showChoiceDialog();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putParcelable(STATE_CAMERA_URI, cameraImageUri);
        outState.putBoolean(STATE_AWAITING_RESULT, awaitingResult);
    }

    @Override
    protected void onDestroy() {
        if (choiceDialog != null && choiceDialog.isShowing()) {
            choiceDialog.dismiss();
        }
        if (progressDialog != null && progressDialog.isShowing()) {
            progressDialog.dismiss();
        }
        if (scanTask != null) {
            scanTask.cancel(true);
        }
        super.onDestroy();
    }

    private void showChoiceDialog() {
        String[] options = {"Pick Image", "Open Camera"};
        choiceDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Scan Chess Position")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        pickImage();
                    } else if (which == 1) {
                        openCamera();
                    }
                })
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private void pickImage() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            awaitingResult = true;
            startActivityForResult(intent, REQUEST_IMAGE_PICK);
        } catch (ActivityNotFoundException e) {
            awaitingResult = false;
            Toast.makeText(this, "No image picker found", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void openCamera() {
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (intent.resolveActivity(getPackageManager()) != null) {
            try {
                File photoFile = new File(getCacheDir(), "scan_camera_img.jpg");
                cameraImageUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photoFile);
                intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                awaitingResult = true;
                startActivityForResult(intent, REQUEST_IMAGE_CAPTURE);
            } catch (Exception e) {
                awaitingResult = false;
                e.printStackTrace();
                Toast.makeText(this, "Could not create file for camera", Toast.LENGTH_SHORT).show();
                finish();
            }
        } else {
            Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        awaitingResult = false;

        if (resultCode == RESULT_OK) {
            if (requestCode == REQUEST_IMAGE_PICK && data != null && data.getData() != null) {
                processImageUri(data.getData());
            } else if (requestCode == REQUEST_IMAGE_CAPTURE && cameraImageUri != null) {
                processImageUri(cameraImageUri);
            } else {
                finish();
            }
        } else {
            finish();
        }
    }

    private void processImageUri(Uri uri) {
        try {
            Bitmap bitmap = decodeSampledBitmap(uri, MAX_DECODE_DIMENSION);

            if (bitmap != null) {
                bitmap = rotateBitmapIfRequired(uri, bitmap);
                scanTask = new ScanTask(bitmap);
                scanTask.execute();
            } else {
                Toast.makeText(this, "Failed to decode image", Toast.LENGTH_SHORT).show();
                finish();
            }
        } catch (Throwable t) {
            t.printStackTrace();
            Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private Bitmap decodeSampledBitmap(Uri uri, int maxDim) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream boundsStream = getContentResolver().openInputStream(uri)) {
            if (boundsStream == null) return null;
            BitmapFactory.decodeStream(boundsStream, null, bounds);
        }

        int sampleSize = 1;
        if (bounds.outWidth > maxDim || bounds.outHeight > maxDim) {
            int halfW = bounds.outWidth / 2;
            int halfH = bounds.outHeight / 2;
            while ((halfW / sampleSize) >= maxDim || (halfH / sampleSize) >= maxDim) {
                sampleSize *= 2;
            }
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        try (InputStream decodeStream = getContentResolver().openInputStream(uri)) {
            if (decodeStream == null) return null;
            return BitmapFactory.decodeStream(decodeStream, null, opts);
        }
    }

    private Bitmap rotateBitmapIfRequired(Uri uri, Bitmap bitmap) {
        InputStream is = null;
        try {
            is = getContentResolver().openInputStream(uri);
            if (is != null) {
                androidx.exifinterface.media.ExifInterface exif = new androidx.exifinterface.media.ExifInterface(is);
                int orientation = exif.getAttributeInt(
                        androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                        androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL);
                int rotation = 0;
                switch (orientation) {
                    case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90:
                        rotation = 90;
                        break;
                    case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180:
                        rotation = 180;
                        break;
                    case androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270:
                        rotation = 270;
                        break;
                }
                if (rotation != 0) {
                    android.graphics.Matrix matrix = new android.graphics.Matrix();
                    matrix.postRotate(rotation);
                    Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                    bitmap.recycle();
                    return rotated;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            if (is != null) {
                try { is.close(); } catch (Exception ignored) {}
            }
        }
        return bitmap;
    }

    private class ScanTask extends AsyncTask<Void, Void, String> {
        private Bitmap bitmap;

        public ScanTask(Bitmap bitmap) {
            this.bitmap = bitmap;
        }

        @Override
        protected void onPreExecute() {
            if (!isFinishing() && !isDestroyed()) {
                progressDialog = ProgressDialog.show(ScanActivity.this, "Scanning", "Running local YOLOv8 inference...", true);
                progressDialog.setOnCancelListener(d -> {
                    cancel(true);
                    finish();
                });
            }
        }

        @Override
        protected String doInBackground(Void... voids) {
            ScannerInference inference = null;
            try {
                inference = new ScannerInference(ScanActivity.this);
                return inference.scanBoard(bitmap);
            } catch (Throwable t) {
                t.printStackTrace();
                return "ERROR: " + t.getMessage();
            } finally {
                if (inference != null) {
                    inference.close();
                }
                if (bitmap != null && !bitmap.isRecycled()) {
                    bitmap.recycle();
                }
            }
        }

        @Override
        protected void onPostExecute(String result) {
            if (!isDestroyed() && progressDialog != null && progressDialog.isShowing()) {
                progressDialog.dismiss();
            }
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (result == null || result.startsWith("ERROR")) {
                Toast.makeText(ScanActivity.this, "Scan failed: " + result, Toast.LENGTH_LONG).show();
                finish();
            } else if (result.equals("8/8/8/8/8/8/8/8 w - - 0 1")) {
                Toast.makeText(ScanActivity.this, "No chess pieces detected. Please ensure the board is clearly visible.", Toast.LENGTH_LONG).show();
                finish();
            } else {
                Toast.makeText(ScanActivity.this, "Scan successful!", Toast.LENGTH_SHORT).show();
                Intent intent = new Intent(ScanActivity.this, EditBoard.class);
                intent.setAction(result);
                intent.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);
                startActivity(intent);
                finish();
            }
        }
    }
}
