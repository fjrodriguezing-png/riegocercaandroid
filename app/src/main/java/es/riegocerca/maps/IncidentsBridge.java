package es.riegocerca.maps;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import org.json.JSONArray;
import org.json.JSONObject;

public final class IncidentsBridge {
    private final Activity activity;
    private final WebView web;
    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    public IncidentsBridge(Activity activity, WebView web) { this.activity=activity; this.web=web; }

    private void respond(boolean ok, String message, JSONArray items) {
        activity.runOnUiThread(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("ok",ok); payload.put("message",message);
                payload.put("items",items == null ? new JSONArray() : items);
                web.evaluateJavascript("window.CRNLIncidentsResult && window.CRNLIncidentsResult(" + payload.toString() + ")",null);
            } catch (Exception ignored) { }
        });
    }
    private void authorized(java.util.function.Consumer<FirebaseUser> onSuccess) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if(user==null) { respond(false,"Inicia sesión como administrador.",null); return; }
        db.collection("admins").document(user.getUid()).get().addOnSuccessListener(doc -> {
            String role=doc.getString("role");
            if(Boolean.TRUE.equals(doc.getBoolean("active")) && ("admin".equals(role)||"principal".equals(role))) onSuccess.accept(user);
            else respond(false,"Cuenta sin permisos de administración.",null);
        }).addOnFailureListener(e -> respond(false,"No se pudo comprobar la autorización.",null));
    }
    @JavascriptInterface public void list() {
        activity.runOnUiThread(() -> authorized(user -> db.collection("incidencias")
            .orderBy("createdAt",Query.Direction.DESCENDING).limit(100).get()
            .addOnSuccessListener(snapshot -> {
                JSONArray items=new JSONArray();
                for(DocumentSnapshot doc:snapshot.getDocuments()) {
                    JSONObject o=new JSONObject();
                    try {
                        o.put("id",doc.getId());
                        o.put("status",doc.getString("status"));
                        o.put("elemento",doc.getString("elemento"));
                        o.put("descripcion",doc.getString("descripcion"));
                        o.put("responsable",doc.getString("responsable"));
                        items.put(o);
                    } catch(Exception ignored) { }
                }
                respond(true,"Incidencias cargadas.",items);
            }).addOnFailureListener(e -> respond(false,"No se pudieron cargar las incidencias.",null))));
    }
    @JavascriptInterface public void assume(String id) {
        activity.runOnUiThread(() -> {
            if(id==null || id.length()<1 || id.length()>180 || id.contains("/")) { respond(false,"Identificador no válido.",null);return; }
            authorized(user -> {
                com.google.firebase.firestore.DocumentReference ref=db.collection("incidencias").document(id);
                db.runTransaction(tx -> {
                    DocumentSnapshot doc=tx.get(ref);
                    if(!doc.exists() || !"pendiente".equals(doc.getString("status"))) throw new IllegalStateException("Incidencia no disponible.");
                    java.util.Map<String,Object> changes=new java.util.HashMap<>();
                    changes.put("status","asumida");
                    changes.put("responsableUid",user.getUid());
                    changes.put("responsable",user.getEmail()==null?user.getUid():user.getEmail());
                    changes.put("asumidaAt",com.google.firebase.firestore.FieldValue.serverTimestamp());
                    tx.update(ref,changes);
                    return null;
                }).addOnSuccessListener(unused -> list())
                  .addOnFailureListener(e -> respond(false,"No se pudo asumir: ya puede estar asignada.",null));
            });
        });
    }
}
