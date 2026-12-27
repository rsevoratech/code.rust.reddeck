package com.rsevora.reddeck;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.MeteringRectangle;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.view.TextureView;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Shows the camera and reports the text of a QR picture. Pictures are read in memory and never kept. */
@SuppressLint("ViewConstructor")
final class ScanView extends TextureView implements TextureView.SurfaceTextureListener {
    interface Found {
        /** Called on the screen's thread. Returns true when this was the right picture. */
        boolean text(String s);
        /** After every camera image; the corners are in pixels of this view. */
        void seen(QrText.Look l);
        void failed(String why);
    }

    private static final int W = 1920, H = 1080;
    /** Zoomed in, so the phone can be held where the camera focuses well. */
    private static final float ZOOM = 1.6f;
    private final Found found;
    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private HandlerThread thread;
    private CameraDevice camera;
    private CameraCharacteristics about;
    private ImageReader reader;
    private CameraCaptureSession session;
    private CaptureRequest.Builder request;
    private Handler back;
    private volatile boolean closed;
    private byte[] image;
    private long lookedAt;

    ScanView(Context c, Found f) {
        super(c);
        found = f;
        setSurfaceTextureListener(this);
    }

    /** Portrait picture that fills all of the parent, which cuts off what sticks out. */
    @Override
    protected void onMeasure(int w, int h) {
        int wide = MeasureSpec.getSize(w), high = MeasureSpec.getSize(h);
        setMeasuredDimension(Math.max(wide, high * H / W), Math.max(high, wide * W / H));
    }

    @Override
    @SuppressLint("MissingPermission") // asked for before this view is shown
    public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
        thread = new HandlerThread("camera");
        thread.start();
        Handler bg = new Handler(thread.getLooper());
        t.setDefaultBufferSize(W, H);
        Surface screen = new Surface(t);
        CameraManager m = getContext().getSystemService(CameraManager.class);
        try {
            String id = null;
            for (String i : m.getCameraIdList()) {
                Integer f = m.getCameraCharacteristics(i).get(CameraCharacteristics.LENS_FACING);
                if (id == null || (f != null && f == CameraCharacteristics.LENS_FACING_BACK)) {
                    id = i;
                    if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) break;
                }
            }
            if (id == null) {
                fail("this phone reports no camera");
                return;
            }
            about = m.getCameraCharacteristics(id);
            reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::look, bg);
            m.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice c) {
                    if (closed) {
                        c.close();
                        return;
                    }
                    camera = c;
                    begin(c, screen, bg);
                }

                @Override
                public void onDisconnected(CameraDevice c) {
                    c.close();
                }

                @Override
                public void onError(CameraDevice c, int e) {
                    c.close();
                    fail("the camera stopped");
                }
            }, bg);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            fail(e.toString());
        }
    }

    private void begin(CameraDevice c, Surface screen, Handler bg) {
        try {
            CaptureRequest.Builder b = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(screen);
            b.addTarget(reader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            centre(b);
            c.createCaptureSession(Arrays.asList(screen, reader.getSurface()), new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    try {
                        session = s;
                        request = b;
                        back = bg;
                        if (!closed) s.setRepeatingRequest(b.build(), null, bg);
                    } catch (CameraAccessException | IllegalStateException e) {
                        fail("the camera stopped");
                    }
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession s) {
                    fail("the camera stopped");
                }
            }, bg);
        } catch (CameraAccessException | IllegalStateException e) {
            fail("the camera stopped");
        }
    }

    /** Zooms in and lets focus and brightness follow the middle, where the bright picture is. */
    private void centre(CaptureRequest.Builder b) {
        Rect all = about.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        Float most = about.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        if (all == null) return;
        float zoom = Math.min(ZOOM, most == null ? 1 : most);
        b.set(CaptureRequest.SCALER_CROP_REGION, middle(all, 1 / zoom));
        MeteringRectangle[] spot = {new MeteringRectangle(middle(all, .35f / zoom), MeteringRectangle.METERING_WEIGHT_MAX - 1)};
        Integer af = about.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);
        Integer ae = about.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE);
        if (af != null && af > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, spot);
        if (ae != null && ae > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, spot);
    }

    private static Rect middle(Rect r, float part) {
        int w = Math.round(r.width() * part / 2), h = Math.round(r.height() * part / 2);
        return new Rect(r.width() / 2 - w, r.height() / 2 - h, r.width() / 2 + w, r.height() / 2 + h);
    }

    boolean hasTorch() {
        return about != null && Boolean.TRUE.equals(about.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
    }

    void torch(boolean on) {
        if (session == null || closed) return;
        try {
            request.set(CaptureRequest.FLASH_MODE, on ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            session.setRepeatingRequest(request.build(), null, back);
        } catch (CameraAccessException | IllegalStateException e) {
            fail(e.toString());
        }
    }

    private void fail(String why) {
        main.post(() -> {
            if (!closed) found.failed(why);
        });
    }

    private void look(ImageReader r) {
        QrText.Look l;
        try (Image i = r.acquireLatestImage()) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (i == null || closed || now - lookedAt < 90) return; // about ten looks a second are plenty
            lookedAt = now;
            Image.Plane p = i.getPlanes()[0];
            ByteBuffer b = p.getBuffer();
            int row = p.getRowStride();
            if (image == null || image.length != row * i.getHeight()) image = new byte[row * i.getHeight()];
            b.get(image, 0, Math.min(b.remaining(), image.length));
            l = QrText.look(image, row, i.getWidth(), i.getHeight());
        } catch (RuntimeException e) {
            if (closed) return; // the camera is just closing
            l = new QrText.Look();
            l.error = e.toString(); // shown on the screen, never swallowed
        }
        QrText.Look seen = l;
        main.post(() -> {
            if (closed) return;
            for (float[] c : seen.corners) { // the sensor lies a quarter turn to the screen
                float x = c[0];
                c[0] = (1 - c[1]) * getWidth();
                c[1] = x * getHeight();
            }
            found.seen(seen);
            if (seen.text != null && found.text(seen.text)) close();
        });
    }

    void close() {
        closed = true;
        session = null;
        if (camera != null) camera.close();
        camera = null;
        if (reader != null) reader.close();
        reader = null;
        if (thread != null) thread.quitSafely();
        thread = null;
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
        close();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture t) {}
}
