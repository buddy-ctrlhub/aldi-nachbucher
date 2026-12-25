package com.buddyapps.aldinachbucher;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

/**
 * Schlägt einen QR-Code / 2D-Barcode ein: die Kamera läuft, es wird
 * ein Bild geschossen und mit ZXing decodiert. Das Ergebnis kommt über
 * setResult zurück.
 */
public class CodeScannerActivity extends Activity {

    static final int REQUEST_CAM = 401;

    private Camera cam;
    private SurfaceView preview;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        preview = new SurfaceView(this);
        root.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAM);
            return;
        }
        openCamera();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CAM && resultCode == RESULT_OK) {
            openCamera();
        }
    }

    private void openCamera() {
        try {
            cam = Camera.open();
            cam.setPreviewDisplay(preview.getHolder());
            cam.startPreview();
            cam.takePicture(null, null, new Camera.PictureCallback() {
                @Override
                public void onPictureTaken(byte[] data, Camera s) {
                    Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (b != null) decode(b);
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "Kamera nicht verfügbar", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void decode(final Bitmap b) {
        if (cam == null || b == null) return;
        try {
            BinaryBitmap bb = toBinaryBitmap(b);
            Result r = new MultiFormatReader().decode(bb);
            if (r != null) {
                Intent out = new Intent();
                out.putExtra("code", r.getText() == null ? "" : r.getText());
                setResult(RESULT_OK, out);
                finish();
            }
        } catch (Exception ignored) {
            // kein lesbares Symbol in diesem Bild
        }
    }

    // Bitmap -> BinaryBitmap (ZXing hat keinen Bitmap-Factory-Konstruktor).
    private static BinaryBitmap toBinaryBitmap(final Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, b.getRowBytes(), 0, 0, w, h);
        int[] data = new int[w * h * 3];
        for (int i = 0; i < px.length; i++) {
            int v = px[i];
            data[i * 3] = (v >> 16) & 0xFF;
            data[i * 3 + 1] = (v >> 8) & 0xFF;
            data[i * 3 + 2] = v & 0xFF;
        }
        com.google.zxing.RGBLuminanceSource src =
                new com.google.zxing.RGBLuminanceSource(w, h, data);
        HybridBinarizer bin = new HybridBinarizer(src);
        return new BinaryBitmap(bin);
    }

    @Override
    protected void onDestroy() {
        if (cam != null) {
            cam.setPreviewCallback(null);
            cam.release();
        }
        super.onDestroy();
    }
}
