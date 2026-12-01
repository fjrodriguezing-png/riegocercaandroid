package es.riegocerca.maps;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.webkit.JavascriptInterface;
import org.json.JSONObject;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import android.content.ClipData;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;

public class MainActivity extends Activity {
    private WebView w;
    private ValueCallback<Uri[]> files;
    private GeolocationPermissions.Callback geo;
    private String origin;

    private static final int LOC = 7;
    private static final int FILE = 8;
    private static final int IMPORT_FILE = 9;
    private static final int SAVE_INCIDENT_PDF = 10;
    private byte[] pendingIncidentPdf;
    private String pendingIncidentMessage;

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

        w.addJavascriptInterface(new MapsBridge(this), "AndroidMaps");
        w.addJavascriptInterface(new ImportBridge(this, IMPORT_FILE), "AndroidImport");
        w.addJavascriptInterface(new IncidentBridge(), "AndroidIncident");

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                try {
                    if (u.startsWith("https://wa.me/") || u.startsWith("https://earth.google.com/")) {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                        if (u.contains("earth.google.com")) i.setPackage("com.google.earth");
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
            public void onGeolocationPermissionsShowPrompt(String o, GeolocationPermissions.Callback c) {
                origin = o;
                geo = c;
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    c.invoke(o, true, true);
                    geo = null;
                } else {
                    requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    }, LOC);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> c, FileChooserParams p) {
                files = c;
                try {
                    startActivityForResult(p.createIntent(), FILE);
                    return true;
                } catch (Exception e) {
                    files = null;
                    return false;
                }
            }
        });

        w.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == IMPORT_FILE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                w.evaluateJavascript("window.importError && window.importError('Importación cancelada')", null);
                return;
            }

            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }

            new Thread(() -> {
                try {
                    JSONArray result = new NativeTabularImporter(MainActivity.this).read(uri);
                    String json = result.toString();
                    runOnUiThread(() -> w.evaluateJavascript(
                            "window.receiveImportedRows && window.receiveImportedRows(" + json + ")", null));
                } catch (Exception e) {
                    final String message = e.getMessage() == null ? "No se pudo leer el archivo" : e.getMessage();
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                        w.evaluateJavascript(
                                "window.importError && window.importError(" + org.json.JSONObject.quote(message) + ")", null);
                    });
                }
            }).start();
            return;
        }

        if (requestCode == SAVE_INCIDENT_PDF) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                incidentResult("Guardado cancelado. No se envió el WhatsApp.");
                pendingIncidentPdf = null;
                pendingIncidentMessage = null;
                return;
            }
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(pendingIncidentPdf);
                out.flush();
                Uri shareUri = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(shareUri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) { }
                incidentResult("PDF guardado. Abriendo WhatsApp con el PDF adjunto…");
                sendWhatsAppMessage(pendingIncidentMessage, shareUri);
            } catch (Exception e) {
                incidentResult("No se pudo guardar el PDF: " + e.getMessage());
            } finally {
                pendingIncidentPdf = null;
                pendingIncidentMessage = null;
            }
            return;
        }

        if (requestCode == FILE && files != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    result = new Uri[count];
                    for (int i = 0; i < count; i++) result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            files.onReceiveValue(result);
            files = null;
        }
    }

    private class IncidentBridge {
        @JavascriptInterface
        public void createIncident(String json) {
            runOnUiThread(() -> {
                try {
                    JSONObject d = new JSONObject(json);
                    pendingIncidentPdf = buildIncidentPdf(d);
                    pendingIncidentMessage = buildWhatsAppMessage(d);
                    String safe = d.optString("number", "INCIDENCIA").replaceAll("[^A-Za-z0-9_-]", "_");
                    Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    save.addCategory(Intent.CATEGORY_OPENABLE);
                    save.setType("application/pdf");
                    save.putExtra(Intent.EXTRA_TITLE, safe + ".pdf");
                    save.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(save, SAVE_INCIDENT_PDF);
                } catch (Exception e) {
                    incidentResult("No se pudo crear la ficha: " + e.getMessage());
                }
            });
        }
    }

    private byte[] buildIncidentPdf(JSONObject d) throws Exception {
        PdfDocument pdf = new PdfDocument();
        PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(595, 842, 1).create());
        Canvas c = page.getCanvas();
        Paint title = new Paint(); title.setTextSize(20); title.setFakeBoldText(true);
        Paint h = new Paint(); h.setTextSize(13); h.setFakeBoldText(true);
        Paint t = new Paint(); t.setTextSize(12);
        int y = 55;
        c.drawText("COMUNIDAD DE REGANTES NOVA LIMIA", 45, y, title); y += 38;
        c.drawText("FICHA DE INCIDENCIA", 45, y, h); y += 28;
        String[][] rows = {
            {"Número", d.optString("number")}, {"Fecha y hora", d.optString("date")},
            {"Elemento", d.optString("element")}, {"Tipo de elemento", d.optString("elementType")},
            {"Problema", d.optString("incidentType")}, {"Urgencia", d.optString("urgency")},
            {"Coordenadas", d.optString("latitude") + ", " + d.optString("longitude")},
            {"Comunicante", d.optString("reporter", "No indicado")}, {"Teléfono", d.optString("phone", "No indicado")}
        };
        for (String[] r : rows) { c.drawText(r[0] + ":",45,y,h); c.drawText(r[1],175,y,t); y += 25; }
        y += 10; c.drawText("Descripción:",45,y,h); y += 22;
        y = drawWrapped(c, d.optString("description"), 45, y, 80, t);
        y += 22; c.drawText("Google Maps:",45,y,h); y += 20;
        y = drawWrapped(c, d.optString("maps"),45,y,80,t);
        y += 35; c.drawText("Seguimiento / reparación:",45,y,h);
        c.drawLine(45,y+25,545,y+25,t); c.drawLine(45,y+60,545,y+60,t); c.drawLine(45,y+95,545,y+95,t);
        pdf.finishPage(page);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        pdf.writeTo(out); pdf.close(); return out.toByteArray();
    }

    private int drawWrapped(Canvas c, String text, int x, int y, int maxChars, Paint p) {
        if (text == null) text = "";
        while (text.length() > maxChars) {
            int cut = text.lastIndexOf(' ', maxChars); if (cut < 1) cut = maxChars;
            c.drawText(text.substring(0, cut), x, y, p); y += 18; text = text.substring(cut).trim();
        }
        if (!text.isEmpty()) { c.drawText(text, x, y, p); y += 18; }
        return y;
    }

    private String buildWhatsAppMessage(JSONObject d) {
        return "INCIDENCIA " + d.optString("number") + "\n" +
                "Elemento: " + d.optString("element") + "\n" +
                "Problema: " + d.optString("incidentType") + "\n" +
                "Urgencia: " + d.optString("urgency") + "\n" +
                "Descripción: " + d.optString("description") + "\n" +
                "Ubicación: " + d.optString("maps") + "\n" +
                "La ficha PDF ha sido guardada en OneDrive.";
    }

    private void sendWhatsAppMessage(String message, Uri pdfUri) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("application/pdf");
        i.putExtra(Intent.EXTRA_TEXT, message);
        i.putExtra(Intent.EXTRA_STREAM, pdfUri);
        i.setClipData(ClipData.newRawUri("Ficha de incidencia CRNL", pdfUri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setPackage("com.whatsapp");
        try {
            startActivity(i);
        } catch (Exception e) {
            i.setPackage(null);
            startActivity(Intent.createChooser(i, "Enviar incidencia con PDF"));
        }
    }

    private void incidentResult(String message) {
        w.evaluateJavascript("window.incidentResult && window.incidentResult(" + JSONObject.quote(message) + ")", null);
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (r == LOC && geo != null) {
            boolean ok = false;
            for (int x : g) ok |= x == PackageManager.PERMISSION_GRANTED;
            geo.invoke(origin, ok, true);
            geo = null;
        }
    }
}
