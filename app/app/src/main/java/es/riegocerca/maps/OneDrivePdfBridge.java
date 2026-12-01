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

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

public final class OneDrivePdfBridge {

    private static final String[] SCOPES = {
            "Files.ReadWrite"
    };

    private static final String GRAPH_AUTHORITY =
            "https://login.microsoftonline.com/common";

    private final Activity activity;
    private final WebView webView;

    private ISingleAccountPublicClientApplication msal;

    public OneDrivePdfBridge(Activity activity, WebView webView) {

        this.activity = activity;
        this.webView = webView;

        PublicClientApplication.createSingleAccountPublicClientApplication(
                activity,
                R.raw.auth_config_single_account,
                new IPublicClientApplication.ISingleAccountApplicationCreatedListener() {

                    @Override
                    public void onCreated(
                            ISingleAccountPublicClientApplication app) {

                        msal = app;
                    }

                    @Override
                    public void onError(MsalException exception) {

                        notifyJs(
                                false,
                                "MSAL: " + safe(exception.getMessage())
                        );
                    }
                }
        );
    }

    @JavascriptInterface
    public void uploadPdf(
            String fileName,
            String base64Pdf) {

        final String safeName = sanitize(fileName);

        if (safeName == null ||
                base64Pdf == null ||
                base64Pdf.length() < 16) {

            notifyJs(
                    false,
                    "PDF o nombre no valido"
            );

            return;
        }

        try {

            String payload = base64Pdf;

            int comma = payload.indexOf(',');

            if (comma >= 0) {
                payload = payload.substring(comma + 1);
            }

            byte[] bytes =
                    Base64.decode(
                            payload,
                            Base64.DEFAULT
                    );

            File file =
                    new File(
                            activity.getCacheDir(),
                            safeName
                    );

            try (FileOutputStream out =
                         new FileOutputStream(file)) {

                out.write(bytes);
            }

            acquireAndUpload(
                    file,
                    safeName
            );

        } catch (Exception e) {

            notifyJs(
                    false,
                    "No se pudo preparar el PDF: "
                            + safe(e.getMessage())
            );
        }
    }

    private void acquireAndUpload(
            File file,
            String fileName) {

        if (msal == null) {

            notifyJs(
                    false,
                    "Microsoft aun no esta preparado. Reintenta."
            );

            return;
        }

        msal.getCurrentAccountAsync(
                new ISingleAccountPublicClientApplication.CurrentAccountCallback() {

                    @Override
                    public void onAccountLoaded(
                            com.microsoft.identity.client.IAccount account) {

                        if (account == null) {

                            interactive(
                                    file,
                                    fileName
                            );

                            return;
                        }

                        msal.acquireTokenSilentAsync(
                                SCOPES,
                                GRAPH_AUTHORITY,
                                new SilentAuthenticationCallback() {

                                    @Override
                                    public void onSuccess(
                                            IAuthenticationResult result) {

                                        upload(
                                                file,
                                                fileName,
                                                result.getAccessToken()
                                        );
                                    }

                                    @Override
                                    public void onError(
                                            MsalException exception) {

                                        interactive(
                                                file,
                                                fileName
                                        );
                                    }
                                }
                        );
                    }

                    @Override
                    public void onAccountChanged(
                            com.microsoft.identity.client.IAccount priorAccount,
                            com.microsoft.identity.client.IAccount currentAccount) {
                    }

                    @Override
                    public void onError(
                            MsalException exception) {

                        interactive(
                                file,
                                fileName
                        );
                    }
                }
        );
    }

    private void interactive(
            File file,
            String fileName) {

        activity.runOnUiThread(() ->

                msal.acquireToken(
                        activity,
                        SCOPES,
                        new AuthenticationCallback() {

                            @Override
                            public void onSuccess(
                                    IAuthenticationResult result) {

                                upload(
                                        file,
                                        fileName,
                                        result.getAccessToken()
                                );
                            }

                            @Override
                            public void onError(
                                    MsalException exception) {

                                notifyJs(
                                        false,
                                        "Inicio de sesion: "
                                                + safe(exception.getMessage())
                                );
                            }

                            @Override
                            public void onCancel() {

                                notifyJs(
                                        false,
                                        "Inicio de sesion cancelado"
                                );
                            }
                        }
                )
        );
    }

    private void upload(
            File file,
            String fileName,
            String token) {

        new Thread(() -> {

            HttpURLConnection connection = null;

            try {

                String encoded =
                        android.net.Uri.encode(fileName);

                URL url = new URL(
                        "https://graph.microsoft.com/v1.0/me/drive/root:/CRNL/PDF/"
                                + encoded
                                + ":/content"
                );

                connection =
                        (HttpURLConnection)
                                url.openConnection();

                connection.setRequestMethod("PUT");
                connection.setDoOutput(true);

                connection.setConnectTimeout(20000);
                connection.setReadTimeout(60000);

                connection.setRequestProperty(
                        "Authorization",
                        "Bearer " + token
                );

                connection.setRequestProperty(
                        "Content-Type",
                        "application/pdf"
                );

                connection.setFixedLengthStreamingMode(
                        file.length()
                );

                try (
                        FileInputStream input =
                                new FileInputStream(file);

                        BufferedOutputStream output =
                                new BufferedOutputStream(
                                        connection.getOutputStream()
                                )
                ) {

                    byte[] buffer =
                            new byte[8192];

                    int read;

                    while (
                            (read = input.read(buffer)) != -1
                    ) {

                        output.write(
                                buffer,
                                0,
                                read
                        );
                    }

                    output.flush();
                }

                int code =
                        connection.getResponseCode();

                if (code >= 200 &&
                        code < 300) {

                    notifyJs(
                            true,
                            "PDF subido a OneDrive/CRNL/PDF/"
                                    + fileName
                    );

                    if (!file.delete()) {
                        file.deleteOnExit();
                    }

                } else {

                    notifyJs(
                            false,
                            "OneDrive devolvio HTTP "
                                    + code
                    );
                }

            } catch (IOException e) {

                notifyJs(
                        false,
                        "Error de red: "
                                + safe(e.getMessage())
                );

            } finally {

                if (connection != null) {
                    connection.disconnect();
                }
            }

        }).start();
    }

    private void notifyJs(
            boolean ok,
            String message) {

        activity.runOnUiThread(() -> {

            Toast.makeText(
                    activity,
                    message,
                    Toast.LENGTH_LONG
            ).show();

            String js =
                    "window.CRNL_onOneDriveResult && "
                            + "window.CRNL_onOneDriveResult("
                            + ok
                            + ","
                            + JSONObject.quote(message)
                            + ")";

            webView.evaluateJavascript(
                    js,
                    null
            );
        });
    }

    private static String sanitize(
            String name) {

        if (name == null) {
            return null;
        }

        String n =
                name.replaceAll(
                        "[^A-Za-z0-9._ -]",
                        "_"
                ).trim();

        if (n.length() == 0) {
            return null;
        }

        if (!n.toLowerCase().endsWith(".pdf")) {
            n += ".pdf";
        }

        if (n.length() > 120) {
            n =
                    n.substring(
                            0,
                            116
                    ) + ".pdf";
        }

        return n;
    }

    private static String safe(
            String text) {

        return text == null
                ? "error desconocido"
                : text;
    }
}
