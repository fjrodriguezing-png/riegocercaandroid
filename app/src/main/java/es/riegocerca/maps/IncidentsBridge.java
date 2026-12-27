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
    // Firestore Timestamp -> fecha local legible, sin mostrar objetos internos.
    private static String readableDate(DocumentSnapshot doc, String field) {
        Object raw = doc.get(field);
        if (raw == null) return "";
        java.util.Date date = null;
        if (raw instanceof com.google.firebase.Timestamp) date = ((com.google.firebase.Timestamp)raw).toDate();
        else if (raw instanceof java.util.Date) date = (java.util.Date)raw;
        if (date != null) {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.forLanguageTag("es-ES"));
            fmt.setTimeZone(java.util.TimeZone.getTimeZone("Europe/Madrid"));
            return fmt.format(date);
        }
        if (raw instanceof String) {
            String value = ((String)raw).trim();
            if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
                return value.substring(8,10)+"/"+value.substring(5,7)+"/"+value.substring(0,4);
            return value;
        }
        return "Fecha no disponible";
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
                        o.put("numero",doc.getString("numero"));
                        o.put("elemento",doc.getString("elemento"));
                        o.put("descripcion",doc.getString("descripcion"));
                        o.put("observaciones",doc.getString("observaciones"));
                        o.put("comunicante",doc.getString("comunicante"));
                        o.put("telefono",doc.getString("telefono"));
                        o.put("responsable",doc.getString("responsable"));
                          o.put("createdAt",readableDate(doc,"createdAt"));
                          o.put("asumidaAt",readableDate(doc,"asumidaAt"));
                          o.put("inicioReparacionAt",readableDate(doc,"inicioReparacionAt"));
                          o.put("solucionadaAt",readableDate(doc,"solucionadaAt"));
                          o.put("ultimoCambioEstadoFecha",readableDate(doc,"ultimoCambioEstadoFecha"));
                          o.put("ultimoCambioEstadoAt",readableDate(doc,"ultimoCambioEstadoAt"));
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
                // Annual sequence is allocated only when an administrator assumes an incident.
                java.util.Calendar clock=java.util.Calendar.getInstance(
                    java.util.TimeZone.getTimeZone("Europe/Madrid"));
                final String year=String.valueOf(clock.get(java.util.Calendar.YEAR));
                com.google.firebase.firestore.DocumentReference counter=
                    db.collection("contadoresIncidencias").document(year);
                db.runTransaction(tx -> {
                    // All reads must precede all writes in a Firestore transaction.
                    DocumentSnapshot doc=tx.get(ref);
                    DocumentSnapshot countDoc=tx.get(counter);
                    if(!doc.exists() || !"pendiente".equals(doc.getString("status")))
                        throw new IllegalStateException("Incidencia no disponible.");
                    if(doc.contains("numero") && doc.getString("numero")!=null
                            && !doc.getString("numero").isEmpty())
                        throw new IllegalStateException("La incidencia ya tiene número.");
                    Long previous=countDoc.exists()?countDoc.getLong("ultimo"):null;
                    long next=(previous==null?0L:previous)+1L;
                    if(next>9999L)throw new IllegalStateException("Se agotó la numeración anual.");
                    String number=String.format(java.util.Locale.ROOT,"%s-%04d",year,next);
                    java.util.Map<String,Object> changes=new java.util.HashMap<>();
                    changes.put("status","asumida");
                    changes.put("responsableUid",user.getUid());
                    changes.put("responsable",user.getEmail()==null?user.getUid():user.getEmail());
                    changes.put("asumidaAt",com.google.firebase.firestore.FieldValue.serverTimestamp());
                    changes.put("numero",number);
                    tx.set(counter,java.util.Collections.singletonMap("ultimo",next));
                    tx.update(ref,changes);
                    return number;
                }).addOnSuccessListener(number -> list())
                  .addOnFailureListener(e -> respond(false,
                      "No se pudo asumir ni numerar la incidencia: " +
                      (e.getMessage()==null?"revisa permisos del contador.":e.getMessage()),null));
            });
        });
    }
}
