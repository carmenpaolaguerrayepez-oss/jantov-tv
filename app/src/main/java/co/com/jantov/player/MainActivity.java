package co.com.jantov.player;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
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
import java.util.List;

public class MainActivity extends Activity {

    private static final String PLAYLIST_URL = "https://raw.githubusercontent.com/carmenpaolaguerrayepez-oss/jantov-tv/main/playlist.json";
    private VideoView videoView;
    private File carpetaLocal;
    private List<File> archivosLocales = new ArrayList<>();
    private int indiceActual = 0;
    private int ultimaVersion = -1;
    private Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        videoView = new VideoView(this);
        setContentView(videoView);

        carpetaLocal = new File(getFilesDir(), "jantov_videos");
        if (!carpetaLocal.exists()) carpetaLocal.mkdirs();

        videoView.setOnCompletionListener(mp -> reproducirSiguiente());
        videoView.setOnErrorListener((mp, what, extra) -> {
            reproducirSiguiente();
            return true;
        });

        cargarVideosGuardados();
        iniciarSincronizacion();
    }

    private void cargarVideosGuardados() {
        File[] files = carpetaLocal.listFiles();
        if (files != null && files.length > 0) {
            archivosLocales.clear();
            for (File f : files) {
                if (f.getName().endsWith(".mp4")) archivosLocales.add(f);
            }
            if (!archivosLocales.isEmpty()) reproducirSiguiente();
        }
    }

    private void reproducirSiguiente() {
        if (archivosLocales.isEmpty()) return;
        if (indiceActual >= archivosLocales.size()) indiceActual = 0;
        videoView.setVideoPath(archivosLocales.get(indiceActual).getAbsolutePath());
        videoView.start();
        indiceActual++;
    }

    private void iniciarSincronizacion() {
        new Thread(() -> {
            try {
                URL url = new URL(PLAYLIST_URL + "?t=" + System.currentTimeMillis());
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder jsonStr = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) jsonStr.append(line);
                reader.close();

                JSONObject json = new JSONObject(jsonStr.toString());
                int version = json.getInt("version");

                if (version != ultimaVersion) {
                    JSONArray videos = json.getJSONArray("videos");
                    List<File> nuevosArchivos = new ArrayList<>();

                    for (int i = 0; i < videos.length(); i++) {
                        String videoUrl = videos.getString(i);
                        File destino = new File(carpetaLocal, "vid_" + version + "_" + i + ".mp4");
                        descargarArchivo(videoUrl, destino);
                        nuevosArchivos.add(destino);
                    }

                    File[] viejos = carpetaLocal.listFiles();
                    if (viejos != null) {
                        for (File f : viejos) {
                            if (!nuevosArchivos.contains(f)) f.delete();
                        }
                    }

                    ultimaVersion = version;
                    handler.post(() -> {
                        archivosLocales = nuevosArchivos;
                        indiceActual = 0;
                        reproducirSiguiente();
                    });
                }
            } catch (Exception e) { }
            handler.postDelayed(this::iniciarSincronizacion, 300000);
        }).start();
    }

    private void descargarArchivo(String urlStr, File destino) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        InputStream in = conn.getInputStream();
        FileOutputStream out = new FileOutputStream(destino);
        byte[] buffer = new byte[4096];
        int bytesRead;
        while ((bytesRead = in.read(buffer)) != -1) out.write(buffer, 0, bytesRead);
        out.close();
        in.close();
    }

    @Override
    public void onBackPressed() { }
}
