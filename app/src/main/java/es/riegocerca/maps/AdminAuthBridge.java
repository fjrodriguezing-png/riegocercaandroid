package es.riegocerca.maps;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import org.json.JSONObject;

/** Access is granted only if Firestore admins/{uid} contains active=true and an allowed role. */
public final class AdminAuthBridge {
    private final Activity activity;
    private final WebView web;
    public AdminAuthBridge(Activity activity, WebView web) { this.activity=activity; this.web=web; }
    private void result(boolean ok, String message, String email, String role) {
        activity.runOnUiThread(() -> {
            try {
                JSONObject data=new JSONObject();
                data.put("ok",ok); data.put("message",message);
                data.put("email",email==null?"":email); data.put("role",role==null?"":role);
                web.evaluateJavascript("window.CRNLAdminAuthResult && window.CRNLAdminAuthResult("+data.toString()+")",null);
            } catch(Exception ignored) { }
        });
    }
    private boolean ready() { return !FirebaseApp.getApps(activity).isEmpty(); }
    @JavascriptInterface public void login(String email,String password) {
        activity.runOnUiThread(() -> {
            if (!ready()) { result(false,"Firebase no está configurado.",null,null);return; }
            FirebaseAuth.getInstance().signInWithEmailAndPassword(email,password).addOnCompleteListener(activity, task -> {
                if (!task.isSuccessful()) { result(false,"No se pudo iniciar sesión. Comprueba las credenciales.",null,null);return; }
                verifyRole();
            });
        });
    }
    private void verifyRole() {
        FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
        if(user==null){result(false,"No hay sesión activa.",null,null);return;}
        FirebaseFirestore.getInstance().collection("admins").document(user.getUid()).get().addOnCompleteListener(activity,task -> {
            if(!task.isSuccessful()||task.getResult()==null||!task.getResult().exists()){
                FirebaseAuth.getInstance().signOut();result(false,"Cuenta sin permisos de administración.",null,null);return;
            }
            Boolean active=task.getResult().getBoolean("active");
            String role=task.getResult().getString("role");
            if(!Boolean.TRUE.equals(active)||!("principal".equals(role)||"admin".equals(role))){
                FirebaseAuth.getInstance().signOut();result(false,"Cuenta sin permisos de administración.",null,null);return;
            }
            result(true,"Sesión autorizada.",user.getEmail(),role);
        });
    }
    @JavascriptInterface public void checkSession(){activity.runOnUiThread(() -> {
        if(ready()&&FirebaseAuth.getInstance().getCurrentUser()!=null)verifyRole();
    });}
    @JavascriptInterface public void logout(){activity.runOnUiThread(() -> {
        if(ready())FirebaseAuth.getInstance().signOut();
        result(false,"Sesión cerrada.",null,null);
    });}
}
