package es.riegocerca.maps;

import android.app.Activity;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import com.microsoft.identity.client.AuthenticationCallback;
import com.microsoft.identity.client.IAuthenticationResult;
import com.microsoft.identity.client.IPublicClientApplication;
import com.microsoft.identity.client.ISingleAccountPublicClientApplication;
import com.microsoft.identity.client.PublicClientApplication;
import com.microsoft.identity.client.SilentAuthenticationCallback;
import com.microsoft.identity.client.exception.MsalException;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public final class OneDrivePdfBridge {
    private static final String[] SCOPES = {"Files.ReadWrite"};
    private static final String GRAPH_AUTHORITY = "https://login.microsoftonline.com/common";
    private final Activity activity;
    private final WebView webView;
    private final OkHttpClient http = new OkHttpClient();
    private ISingleAccountPublicClientApplication msal;

    public OneDrivePdfBridge(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        PublicClientApplication.createSingleAccountPublicClientApplication(
                activity,
                R.raw.auth_config_single_account,
                new IPublicClientApplication.ISingleAccountApplicationCreatedListener() {
                    @Override public void onCreated(ISingleAccountPublicClientApplication app) { msal = app; }
                    @Override public void onError(MsalException exception) { notifyJs(false, "MSAL: " + safe(exception.getMessage())); }
                });
    }

    @JavascriptInterface
    public void uploadPdf(String fileName, String base64Pdf) {
        final String safeName = sanitize(fileName);
        if (safeName == null || base64Pdf == null || base64Pdf.length() < 16) {
            notifyJs(false, "PDF o nombre no valido");
            return;
        }
        try {
            String payload = base64Pdf;
            int comma = payload.indexOf(',');
            if (comma >= 0) payload = payload.substring(comma + 1);
            byte[] bytes = Base64.decode(payload, Base64.DEFAULT);
            File file = new File(activity.getCacheDir(), safeName);
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); }
            acquireAndUpload(file, safeName);
        } catch (Exception e) {
            notifyJs(false, "No se pudo preparar el PDF: " + safe(e.getMessage()));
        }
    }

    private void acquireAndUpload(File file, String fileName) {
        if (msal == null) { notifyJs(false, "Microsoft aun no esta preparado. Reintenta."); return; }
        msal.getCurrentAccountAsync(new ISingleAccountPublicClientApplication.CurrentAccountCallback() {
            @Override public void onAccountLoaded(com.microsoft.identity.client.IAccount account) {
                if (account == null) { interactive(file, fileName); return; }
                msal.acquireTokenSilentAsync(SCOPES, GRAPH_AUTHORITY,
                        new SilentAuthenticationCallback() {
                            @Override public void onSuccess(IAuthenticationResult result) { upload(file, fileName, result.getAccessToken()); }
                            @Override public void onError(MsalException exception) { interactive(file, fileName); }
                        });
            }
            @Override public void onAccountChanged(com.microsoft.identity.client.IAccount prior, com.microsoft.identity.client.IAccount current) {}
            @Override public void onError(MsalException exception) { interactive(file, fileName); }
        });
    }

    private void interactive(File file, String fileName) {
        activity.runOnUiThread(() -> msal.acquireToken(activity, SCOPES, new AuthenticationCallback() {
            @Override public void onSuccess(IAuthenticationResult result) { upload(file, fileName, result.getAccessToken()); }
            @Override public void onError(MsalException exception) { notifyJs(false, "Inicio de sesion: " + safe(exception.getMessage())); }
            @Override public void onCancel() { notifyJs(false, "Inicio de sesion cancelado"); }
        }));
    }

    private void upload(File file, String fileName, String token) {
        new Thread(() -> {
            String encoded = android.net.Uri.encode(fileName);
            String url = "https://graph.microsoft.com/v1.0/me/drive/root:/CRNL/PDF/" + encoded + ":/content";
            RequestBody body = RequestBody.create(file, MediaType.parse("application/pdf"));
            Request request = new Request.Builder().url(url).put(body)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/pdf").build();
            try (Response response = http.newCall(request).execute()) {
                if (response.isSuccessful()) notifyJs(true, "PDF subido a OneDrive/CRNL/PDF/" + fileName);
                else notifyJs(false, "OneDrive devolvio HTTP " + response.code());
            } catch (IOException e) { notifyJs(false, "Error de red: " + safe(e.getMessage())); }
        }).start();
    }

    private void notifyJs(boolean ok, String message) {
        activity.runOnUiThread(() -> {
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            String js = "window.CRNL_onOneDriveResult && window.CRNL_onOneDriveResult(" + ok + "," + JSONObject.quote(message) + ")";
            webView.evaluateJavascript(js, null);
        });
    }

    private static String sanitize(String name) {
        if (name == null) return null;
        String n = name.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (n.length() == 0) return null;
        if (!n.toLowerCase().endsWith(".pdf")) n += ".pdf";
        return n.length() > 120 ? n.substring(0, 116) + ".pdf" : n;
    }
    private static String safe(String s) { return s == null ? "error desconocido" : s; }
}
dependencies {
    implementation 'com.microsoft.identity.client:msal:8.3.0'
    implementation 'com.squareup.okhttp3:okhttp:4.12.0'
}
