package co.com.jantov.player;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {

    private static final String PLAYLIST_URL = "https://raw.githubusercontent.com/carmenpaolaguerrayepez-oss/jantov-tv/main/playlist.json";
    private static final long SYNC_INTERVAL_MS = 300_000L; // 5 minutos
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;

    private FrameLayout rootLayout;
    private VideoView videoView;
    private File carpetaLocal;
    private final List<File> archivosLocales = new ArrayList<>();
    private int indiceActual = 0;
    private int ultimaVersion = -1;
    private volatile boolean isSyncing = false;
    private volatile boolean isActivityDestroyed = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable syncRunnable = this::iniciarSincronizacion;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_FULLSCREEN
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        );

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        videoView = new VideoView(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
        );
        rootLayout.addView(videoView, params);
        setContentView(rootLayout);

        ocultarBarrasSistema();

        carpetaLocal = new File(getFilesDir(), "jantov_videos");
        if (!carpetaLocal.exists()) {
            //noinspection ResultOfMethodCallIgnored
            carpetaLocal.mkdirs();
        }
        limpiarTemporalesHuerfanos();

        videoView.setOnPreparedListener(mp -> {
            mp.setLooping(archivosLocales.size() == 1);
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            videoView.start();
        });

        videoView.setOnCompletionListener(mp -> {
            if (archivosLocales.size() == 1) {
                mp.seekTo(0);
                mp.start();
            } else {
                reproducirSiguiente();
            }
        });

        videoView.setOnErrorListener((mp, what, extra) -> {
            handler.postDelayed(this::reproducirSiguiente, 500);
            return true;
        });

        cargarVideosGuardados();
        handler.post(syncRunnable);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ocultarBarrasSistema();
        if (!archivosLocales.isEmpty() && !videoView.isPlaying()) {
            videoView.start();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            ocultarBarrasSistema();
        }
    }

    @Override
    protected void onDestroy() {
        isActivityDestroyed = true;
        handler.removeCallbacks(syncRunnable);
        if (videoView != null) {
            videoView.stopPlayback();
        }
        super.onDestroy();
    }

    private void ocultarBarrasSistema() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            View decorView = getWindow().getDecorView();
            decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
            );
        }
    }

    private void limpiarTemporalesHuerfanos() {
        File[] files = carpetaLocal.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().endsWith(".tmp")) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private void cargarVideosGuardados() {
        File[] files = carpetaLocal.listFiles((dir, name) -> name.endsWith(".mp4") && !name.endsWith(".tmp"));
        if (files != null && files.length > 0) {
            Arrays.sort(files, Comparator.comparing(File::getName));
            archivosLocales.clear();
            for (File f : files) {
                if (f.length() > 0) {
                    archivosLocales.add(f);
                }
            }
            if (!archivosLocales.isEmpty()) {
                indiceActual = 0;
                reproducirSiguiente();
            }
        }
    }

    private void reproducirSiguiente() {
        if (isActivityDestroyed || archivosLocales.isEmpty()) return;
        if (indiceActual >= archivosLocales.size()) {
            indiceActual = 0;
        }
        File videoFile = archivosLocales.get(indiceActual);
        indiceActual++;

        if (!videoFile.exists() || videoFile.length() == 0) {
            if (archivosLocales.size() > 1) {
                handler.postDelayed(this::reproducirSiguiente, 250);
            }
            return;
        }

        videoView.stopPlayback();
        videoView.setVideoPath(videoFile.getAbsolutePath());
        videoView.requestFocus();
        videoView.start();
    }

    private void iniciarSincronizacion() {
        if (isActivityDestroyed) return;
        handler.removeCallbacks(syncRunnable);

        if (isSyncing) {
            handler.postDelayed(syncRunnable, SYNC_INTERVAL_MS);
            return;
        }
        isSyncing = true;

        new Thread(() -> {
            try {
                URL url = new URL(PLAYLIST_URL + "?t=" + System.currentTimeMillis());
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);

                int responseCode = conn.getResponseCode();
                if (responseCode != HttpURLConnection.HTTP_OK) {
                    conn.disconnect();
                    return;
                }

                StringBuilder jsonStr = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        jsonStr.append(line);
                    }
                } finally {
                    conn.disconnect();
                }

                JSONObject json = new JSONObject(jsonStr.toString());
                int version = json.getInt("version");

                if (version != ultimaVersion) {
                    JSONArray videos = json.getJSONArray("videos");
                    List<File> nuevosArchivos = new ArrayList<>();

                    for (int i = 0; i < videos.length(); i++) {
                        String videoUrl = videos.getString(i);
                        File destinoFinal = new File(carpetaLocal, String.format("vid_%03d_%03d.mp4", version, i));
                        File destinoTemp = new File(carpetaLocal, String.format("vid_%03d_%03d.mp4.tmp", version, i));

                        if (destinoFinal.exists() && destinoFinal.length() > 0) {
                            nuevosArchivos.add(destinoFinal);
                        } else {
                            descargarArchivoAtomico(videoUrl, destinoTemp, destinoFinal);
                            if (destinoFinal.exists() && destinoFinal.length() > 0) {
                                nuevosArchivos.add(destinoFinal);
                            }
                        }
                    }

                    if (!nuevosArchivos.isEmpty()) {
                        File[] existentes = carpetaLocal.listFiles();
                        if (existentes != null) {
                            for (File f : existentes) {
                                if (!nuevosArchivos.contains(f)) {
                                    //noinspection ResultOfMethodCallIgnored
                                    f.delete();
                                }
                            }
                        }

                        ultimaVersion = version;
                        handler.post(() -> {
                            if (!isActivityDestroyed) {
                                archivosLocales.clear();
                                archivosLocales.addAll(nuevosArchivos);
                                indiceActual = 0;
                                reproducirSiguiente();
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
            } finally {
                isSyncing = false;
                if (!isActivityDestroyed) {
                    handler.postDelayed(syncRunnable, SYNC_INTERVAL_MS);
                }
            }
        }).start();
    }

    private void descargarArchivoAtomico(String urlStr, File tempFile, File finalFile) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new Exception("HTTP error: " + conn.getResponseCode());
            }

            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tempFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                }
                out.flush();
            }

            if (tempFile.length() > 0) {
                if (finalFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    finalFile.delete();
                }
                if (!tempFile.renameTo(finalFile)) {
                    throw new Exception("No se pudo renombrar archivo temporal");
                }
            }
        } finally {
            if (tempFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @Override
    public void onBackPressed() {
        // Bloqueado para mantener el reproductor activo en TV Box
    }
}
