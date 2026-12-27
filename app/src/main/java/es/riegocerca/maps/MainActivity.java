package es.riegocerca.maps;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {

    private WebView w;
    private long lastBackAt = 0L;
    private boolean backPending = false;
    private CRNLArchiveBridge archiveBridge;
    private CRNLPdfArchiveBridge pdfArchiveBridge;
    private ValueCallback<Uri[]> files;
    private Uri pendingCameraUri;
    private GeolocationPermissions.Callback geo;
    private String origin;

    private static final int LOC = 7;
    private static final int FILE = 8;
    private static final int IMPORT_FILE = 9;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);

        w = new WebView(this);
        setContentView(w);

        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);

        w.addJavascriptInterface(
                new MapsBridge(this),
                "AndroidMaps"
        );

        w.addJavascriptInterface(
                new ImportBridge(this, IMPORT_FILE),
                "AndroidImport"
        );

        w.addJavascriptInterface(
                new IncidentBridge(),
                "AndroidIncident"
        );
        w.addJavascriptInterface(new AdminAuthBridge(this,w), "AndroidAdminAuth");
        w.addJavascriptInterface(new IncidentsBridge(this,w), "AndroidIncidents");
        w.addJavascriptInterface(new IncidentsRepairBridge(this,w), "AndroidRepair");
        w.addJavascriptInterface(new ReganteIncidentBridge(this,w), "AndroidRegante");
        w.addJavascriptInterface(new CRNLPhotoBridge(this,w), "AndroidPhoto");
        archiveBridge = new CRNLArchiveBridge(this,w);
        w.addJavascriptInterface(archiveBridge, "AndroidArchive");
        pdfArchiveBridge = new CRNLPdfArchiveBridge(this,w);
        w.addJavascriptInterface(pdfArchiveBridge, "AndroidPdfArchive");

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView v,
                    String u
            ) {
                try {
                    if (u.startsWith("https://wa.me/")
                            || u.startsWith("https://earth.google.com/")) {

                        Intent i =
                                new Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(u)
                                );

                        if (u.contains("earth.google.com")) {
                            i.setPackage("com.google.earth");
                        }

                        try {
                            startActivity(i);
                        } catch (Exception e) {
                            i.setPackage(null);
                            startActivity(i);
                        }

                        return true;
                    }
                } catch (Exception ignored) {
                }

                return false;
            }
        });

        w.setWebChromeClient(new WebChromeClient() {

            @Override
            public void onGeolocationPermissionsShowPrompt(
                    String o,
                    GeolocationPermissions.Callback c
            ) {
                origin = o;
                geo = c;

                if (checkSelfPermission(
                        Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(
                        Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED) {

                    c.invoke(o, true, true);
                    geo = null;

                } else {

                    requestPermissions(
                            new String[]{
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                            },
                            LOC
                    );
                }
            }

            @Override
            public boolean onShowFileChooser(
                    WebView v,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params
            ) {
                if (files != null) files.onReceiveValue(null);
                files = callback;
                pendingCameraUri = null;
                try {
                    // Other file pickers (such as imports) retain their original behavior.
                    boolean image = false;
                    String[] types = params.getAcceptTypes();
                    if (types != null) for (String type : types) {
                        if (type != null && type.toLowerCase(java.util.Locale.ROOT).contains("image")) image = true;
                    }
                    if (!image) {
                        startActivityForResult(params.createIntent(), FILE);
                        return true;
                    }
                    Intent gallery = new Intent(Intent.ACTION_GET_CONTENT);
                    gallery.setType("image/*");
                    gallery.addCategory(Intent.CATEGORY_OPENABLE);
                    Intent chooser = Intent.createChooser(gallery, "Adjuntar fotografía");
                    // MediaStore supplies a content:// URI; no file:// exposure or FileProvider needed.
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, "nova_limia_" + System.currentTimeMillis() + ".jpg");
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    pendingCameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (pendingCameraUri != null) {
                        Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        camera.putExtra(MediaStore.EXTRA_OUTPUT, pendingCameraUri);
                        camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        if (camera.resolveActivity(getPackageManager()) != null) {
                            camera.setClipData(android.content.ClipData.newUri(getContentResolver(), "Foto incidencia Nova Limia", pendingCameraUri));
                            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                        } else {
                            getContentResolver().delete(pendingCameraUri, null, null);
                            pendingCameraUri = null;
                        }
                    }
                    startActivityForResult(chooser, FILE);
                    return true;
                } catch (Exception e) {
                    if (pendingCameraUri != null) {
                        try { getContentResolver().delete(pendingCameraUri, null, null); } catch (Exception ignored) {}
                        pendingCameraUri = null;
                    }
                    files.onReceiveValue(null);
                    files = null;
                    return true;
                }
            }
        });

        w.loadUrl(
                "file:///android_asset/index.html"
        );
        openQrIncident(getIntent());
    }

    // QR: acceso a una incidencia mediante enlace, solo para administradores autenticados.
    private void openQrIncident(Intent intent) {
        if(intent==null || intent.getData()==null)return;
        Uri uri=intent.getData();
        if(!"novalimia".equals(uri.getScheme()) || !"incidencia".equals(uri.getHost()))return;
        java.util.List<String> parts=uri.getPathSegments();
        if(parts.size()!=1 || parts.get(0).isEmpty() || parts.get(0).length()>180)return;
        final String id=parts.get(0);
        com.google.firebase.auth.FirebaseUser user=com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if(user==null || user.isAnonymous()) {
            new android.app.AlertDialog.Builder(this).setTitle("Acceso restringido")
              .setMessage("Abre Administración e inicia sesión. Después vuelve a escanear el QR.")
              .setPositiveButton("Entendido",null).show();return;
        }
        com.google.firebase.firestore.FirebaseFirestore db=com.google.firebase.firestore.FirebaseFirestore.getInstance();
        db.collection("admins").document(user.getUid()).get().addOnSuccessListener(admin -> {
            String role=admin.getString("role");
            if(!Boolean.TRUE.equals(admin.getBoolean("active")) || !("admin".equals(role)||"principal".equals(role))){
                new android.app.AlertDialog.Builder(this).setMessage("No tienes acceso de administrador.").setPositiveButton("Cerrar",null).show();return;
            }
            db.collection("incidencias").document(id).get().addOnSuccessListener(doc -> {
                if(!doc.exists()){new android.app.AlertDialog.Builder(this).setMessage("Incidencia no encontrada.").setPositiveButton("Cerrar",null).show();return;}
                String number=doc.getString("numero");
                String body="Número: "+(number==null?id:number)+"\nElemento: "+safeQr(doc.getString("elemento"))+"\nEstado: "+safeQr(doc.getString("status"))+"\nDescripción: "+safeQr(doc.getString("descripcion"))+"\nObservaciones: "+safeQr(doc.getString("observaciones"));
                new android.app.AlertDialog.Builder(this).setTitle("Ficha de incidencia").setMessage(body).setPositiveButton("Cerrar",null).show();
            }).addOnFailureListener(e -> new android.app.AlertDialog.Builder(this).setMessage("No se pudo consultar la incidencia.").setPositiveButton("Cerrar",null).show());
        }).addOnFailureListener(e -> new android.app.AlertDialog.Builder(this).setMessage("No se pudo comprobar el acceso.").setPositiveButton("Cerrar",null).show());
    }
    private static String safeQr(String value){return value==null?"":value;}
    @Override
    protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);openQrIncident(intent);}

    @Override
    protected void onActivityResult(
            int requestCode,
            int resultCode,
            Intent data
    ) {
        super.onActivityResult(
                requestCode,
                resultCode,
                data
        );
        if (archiveBridge != null && archiveBridge.onActivityResult(requestCode, resultCode, data)) return;
        if (pdfArchiveBridge != null && pdfArchiveBridge.onActivityResult(requestCode, resultCode, data)) return;

        if (requestCode == IMPORT_FILE) {

            if (resultCode != RESULT_OK
                    || data == null
                    || data.getData() == null) {

                w.evaluateJavascript(
                        "window.importError && window.importError('Importación cancelada')",
                        null
                );

                return;
            }

            Uri uri = data.getData();

            try {
                getContentResolver()
                        .takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        );
            } catch (Exception ignored) {
            }

            new Thread(() -> {

                try {

                    JSONArray result =
                            new NativeTabularImporter(
                                    MainActivity.this
                            ).read(uri);

                    String json =
                            result.toString();

                    runOnUiThread(() ->
                            w.evaluateJavascript(
                                    "window.receiveImportedRows && window.receiveImportedRows("
                                            + json
                                            + ")",
                                    null
                            )
                    );

                } catch (Exception e) {

                    final String message =
                            e.getMessage() == null
                                    ? "No se pudo leer el archivo"
                                    : e.getMessage();

                    runOnUiThread(() -> {

                        Toast.makeText(
                                MainActivity.this,
                                message,
                                Toast.LENGTH_LONG
                        ).show();

                        w.evaluateJavascript(
                                "window.importError && window.importError("
                                        + JSONObject.quote(message)
                                        + ")",
                                null
                        );
                    });
                }

            }).start();

            return;
        }

        if (requestCode == FILE) {
            Uri[] result = null;
            if (resultCode == RESULT_OK) {
                if (data != null && data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    result = new Uri[count];
                    for (int i = 0; i < count; i++) result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data != null && data.getData() != null) {
                    result = new Uri[]{data.getData()};
                } else if (pendingCameraUri != null) {
                    result = new Uri[]{pendingCameraUri};
                }
            }
            // Remove the empty reserved camera item when the user picked gallery or cancelled.
            boolean usedCamera = result != null && result.length == 1 && pendingCameraUri != null
                    && pendingCameraUri.equals(result[0]);
            if (!usedCamera && pendingCameraUri != null) {
                try { getContentResolver().delete(pendingCameraUri, null, null); } catch (Exception ignored) {}
            }
            pendingCameraUri = null;
            if (files != null) files.onReceiveValue(result);
            files = null;
            return;
        }
    }

    private class IncidentBridge {

        @JavascriptInterface
        public void createIncident(
                String json
        ) {

            runOnUiThread(() -> {

                try {

                    JSONObject d =
                            new JSONObject(json);

                    byte[] pdfBytes =
                            buildIncidentPdf(d);

                    String safe =
                            d.optString(
                                    "number",
                                    "INCIDENCIA"
                            ).replaceAll(
                                    "[^A-Za-z0-9_-]",
                                    "_"
                            );

                    String fileName =
                            safe + ".pdf";

                    String message =
                            buildWhatsAppMessage(d);

                    saveIncidentPdfAutomatically(
                            pdfBytes,
                            fileName,
                            message
                    );

                } catch (Exception e) {

                    incidentResult(
                            "No se pudo crear la ficha: "
                                    + e.getMessage()
                    );
                }
            });
        }
    }

    private void saveIncidentPdfAutomatically(
            byte[] pdfBytes,
            String fileName,
            String whatsappMessage
    ) {

        if (Build.VERSION.SDK_INT
                < Build.VERSION_CODES.Q) {

            incidentResult(
                    "El guardado automático requiere Android 10 o superior."
            );

            return;
        }

        new Thread(() -> {

            Uri uri = null;

            try {

                ContentResolver resolver =
                        getContentResolver();

                ContentValues values =
                        new ContentValues();

                values.put(
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        fileName
                );

                values.put(
                        MediaStore.MediaColumns.MIME_TYPE,
                        "application/pdf"
                );

                values.put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS
                                + "/CRNL/Incidencias"
                );

                values.put(
                        MediaStore.MediaColumns.IS_PENDING,
                        1
                );

                uri = resolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        values
                );

                if (uri == null) {

                    throw new Exception(
                            "Android no pudo crear el archivo PDF"
                    );
                }

                try (OutputStream out =
                             resolver.openOutputStream(uri)) {

                    if (out == null) {

                        throw new Exception(
                                "No se pudo abrir el archivo PDF"
                        );
                    }

                    out.write(pdfBytes);
                    out.flush();
                }

                ContentValues completed =
                        new ContentValues();

                completed.put(
                        MediaStore.MediaColumns.IS_PENDING,
                        0
                );

                resolver.update(
                        uri,
                        completed,
                        null,
                        null
                );

                runOnUiThread(() -> {

                    incidentResult(
                            "PDF guardado automáticamente en Descargas/CRNL/Incidencias"
                    );

                    sendWhatsAppMessage(
                            whatsappMessage
                    );
                });

            } catch (Exception e) {

                if (uri != null) {

                    try {

                        getContentResolver()
                                .delete(
                                        uri,
                                        null,
                                        null
                                );

                    } catch (Exception ignored) {
                    }
                }

                final String error =
                        e.getMessage() == null
                                ? "Error desconocido"
                                : e.getMessage();

                runOnUiThread(() ->
                        incidentResult(
                                "No se pudo guardar el PDF: "
                                        + error
                        )
                );
            }

        }).start();
    }

    private byte[] buildIncidentPdf(
            JSONObject d
    ) throws Exception {

        PdfDocument pdf =
                new PdfDocument();

        PdfDocument.Page page =
                pdf.startPage(
                        new PdfDocument.PageInfo.Builder(
                                595,
                                842,
                                1
                        ).create()
                );

        Canvas c =
                page.getCanvas();

        Paint title =
                new Paint();

        title.setTextSize(20);
        title.setFakeBoldText(true);

        Paint h =
                new Paint();

        h.setTextSize(13);
        h.setFakeBoldText(true);

        Paint t =
                new Paint();

        t.setTextSize(12);

        int y = 55;

        c.drawText(
                "COMUNIDAD DE REGANTES NOVA LIMIA",
                45,
                y,
                title
        );

        y += 38;

        c.drawText(
                "FICHA DE INCIDENCIA",
                45,
                y,
                h
        );
        String numeroVisible = d.optString("number", "");
        if (!numeroVisible.isEmpty()) {
            float anchoNumero = h.measureText(numeroVisible);
            c.drawText(numeroVisible, 545 - anchoNumero, y, h);
        }

        y += 28;

        String[][] rows = {

                {
                        "Número",
                        d.optString("number")
                },

                {
                        "Fecha y hora",
                        d.optString("date")
                },

                {
                        "Elemento",
                        d.optString("element")
                },

                {
                        "Tipo de elemento",
                        d.optString("elementType")
                },

                {
                        "Problema",
                        d.optString("incidentType")
                },

                {
                        "Urgencia",
                        d.optString("urgency")
                },

                {
                        "Coordenadas",
                        d.optString("latitude")
                                + ", "
                                + d.optString("longitude")
                },

                {
                        "Comunicante",
                        d.optString(
                                "reporter",
                                "No indicado"
                        )
                },

                {
                        "Teléfono",
                        d.optString(
                                "phone",
                                "No indicado"
                        )
                }
        };

        for (String[] r : rows) {

            c.drawText(
                    r[0] + ":",
                    45,
                    y,
                    h
            );

            c.drawText(
                    r[1],
                    175,
                    y,
                    t
            );

            y += 25;
        }

        y += 10;

        c.drawText(
                "Descripción:",
                45,
                y,
                h
        );

        y += 22;

        y = drawWrapped(
                c,
                d.optString("description"),
                45,
                y,
                80,
                t
        );

        y += 22;

        c.drawText(
                "Google Maps:",
                45,
                y,
                h
        );

        y += 20;

        y = drawWrapped(
                c,
                d.optString("maps"),
                45,
                y,
                80,
                t
        );

        y += 35;

        c.drawText(
                "Seguimiento / reparación:",
                45,
                y,
                h
        );

        c.drawLine(
                45,
                y + 25,
                545,
                y + 25,
                t
        );

        c.drawLine(
                45,
                y + 60,
                545,
                y + 60,
                t
        );

        c.drawLine(
                45,
                y + 95,
                545,
                y + 95,
                t
        );

        pdf.finishPage(page);

        ByteArrayOutputStream out =
                new ByteArrayOutputStream();

        pdf.writeTo(out);
        pdf.close();

        return out.toByteArray();
    }

    private int drawWrapped(
            Canvas c,
            String text,
            int x,
            int y,
            int maxChars,
            Paint p
    ) {

        if (text == null) {
            text = "";
        }

        while (text.length() > maxChars) {

            int cut =
                    text.lastIndexOf(
                            ' ',
                            maxChars
                    );

            if (cut < 1) {
                cut = maxChars;
            }

            c.drawText(
                    text.substring(
                            0,
                            cut
                    ),
                    x,
                    y,
                    p
            );

            y += 18;

            text =
                    text.substring(cut)
                            .trim();
        }

        if (!text.isEmpty()) {

            c.drawText(
                    text,
                    x,
                    y,
                    p
            );

            y += 18;
        }

        return y;
    }

    private String buildWhatsAppMessage(
            JSONObject d
    ) {

        return "INCIDENCIA "
                + d.optString("number")
                + "\n"
                + "Elemento: "
                + d.optString("element")
                + "\n"
                + "Problema: "
                + d.optString("incidentType")
                + "\n"
                + "Urgencia: "
                + d.optString("urgency")
                + "\n"
                + "Descripción: "
                + d.optString("description")
                + "\n"
                + "Ubicación: "
                + d.optString("maps")
                + "\n"
                + "La ficha PDF ha sido guardada en el teléfono.";
    }

    private void sendWhatsAppMessage(
            String message
    ) {

        try {

            Intent i =
                    new Intent(
                            Intent.ACTION_SEND
                    );

            i.setType("text/plain");

            i.putExtra(
                    Intent.EXTRA_TEXT,
                    message
            );

            i.setPackage(
                    "com.whatsapp"
            );

            startActivity(i);

        } catch (Exception e) {

            Intent i =
                    new Intent(
                            Intent.ACTION_SEND
                    );

            i.setType("text/plain");

            i.putExtra(
                    Intent.EXTRA_TEXT,
                    message
            );

            startActivity(
                    Intent.createChooser(
                            i,
                            "Enviar incidencia"
                    )
            );
        }
    }

    private void incidentResult(
            String message
    ) {

        w.evaluateJavascript(
                "window.incidentResult && window.incidentResult("
                        + JSONObject.quote(message)
                        + ")",
                null
        );
    }

    @Override
    public void onRequestPermissionsResult(
            int r,
            String[] p,
            int[] g
    ) {

        super.onRequestPermissionsResult(
                r,
                p,
                g
        );

        if (r == LOC
                && geo != null) {

            boolean ok = false;

            for (int x : g) {
                ok |= x
                        == PackageManager.PERMISSION_GRANTED;
            }

            geo.invoke(
                    origin,
                    ok,
                    true
            );

            geo = null;
        }
    }
    /** Botón Atrás de Android: navegación de la interfaz WebView, no historial de páginas. */
    @Override
    public void onBackPressed() {
        if (w == null) { super.onBackPressed(); return; }
        if (backPending) return;
        backPending = true;
        w.evaluateJavascript("(function(){try{\nvar hidden=function(el){return !el||el.classList.contains('hidden')||getComputedStyle(el).display==='none';};\nvar splash=document.getElementById('splash'),menu=document.getElementById('menu');\nvar form=document.getElementById('incidentForm');\nif(form&&!hidden(form)){form.classList.add('hidden');return 'handled';}\nvar visible=Array.prototype.filter.call(document.querySelectorAll('.screen'),function(el){return !hidden(el);});\nif(visible.length){visible.forEach(function(el){el.classList.add('hidden');});\n if(splash)splash.classList.add('f7Open');\n if(menu)menu.classList.remove('hidden');window.scrollTo(0,0);return 'handled';}\nif(menu&&!hidden(menu)){menu.classList.add('hidden');\n if(splash){splash.classList.remove('f7Open');splash.classList.remove('out');}\n window.scrollTo(0,0);return 'handled';}\nif(splash&&splash.classList.contains('f7Open')){splash.classList.remove('f7Open');splash.classList.remove('out');return 'handled';}\nreturn 'exit';\n}catch(e){return 'exit';}})()", result -> {
            backPending = false;
            if ("\"handled\"".equals(result)) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastBackAt < 2000L) {
                finish();
            } else {
                lastBackAt = now;
                Toast.makeText(this, "Pulsa Atrás otra vez para salir", Toast.LENGTH_SHORT).show();
            }
        });
    }

}
