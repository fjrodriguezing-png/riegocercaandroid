package es.riegocerca.maps;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;

/** Fase 4: puente adicional; conserva IncidentsBridge y AdminAuthBridge existentes. */
public final class IncidentsRepairBridge {
 private final Activity activity;
 private final WebView web;
 private final FirebaseFirestore db = FirebaseFirestore.getInstance();
 public IncidentsRepairBridge(Activity activity, WebView web) { this.activity=activity; this.web=web; }
 private void result(boolean ok,String message) {
  activity.runOnUiThread(() -> {
   try {
    JSONObject obj=new JSONObject();obj.put("ok",ok);obj.put("message",message);
    web.evaluateJavascript("window.CRNLRepairResult && window.CRNLRepairResult("+obj.toString()+")",null);
   } catch(Exception ignored) { }
  });
 }
 @JavascriptInterface public void changeStatus(String id,String next,String notes) {
  activity.runOnUiThread(() -> {
   if(id==null || id.isEmpty() || id.length()>180 || id.contains("/")) { result(false,"Identificador no válido.");return; }
   if(!"en_reparacion".equals(next) && !"solucionada".equals(next)) { result(false,"Estado no permitido.");return; }
   String observations=notes==null?"":notes.trim();
   if(observations.length()>2000) { result(false,"Las observaciones son demasiado largas.");return; }
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null) { result(false,"Inicia sesión.");return; }
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(roleDoc -> {
    String role=roleDoc.getString("role");
    if(!Boolean.TRUE.equals(roleDoc.getBoolean("active")) || !("principal".equals(role)||"admin".equals(role))) { result(false,"Sin permisos.");return; }
    final boolean principal="principal".equals(role);
    DocumentReference ref=db.collection("incidencias").document(id);
    db.runTransaction(tx -> {
     DocumentSnapshot incident=tx.get(ref);
     if(!incident.exists()) throw new IllegalStateException("Incidencia inexistente.");
     if(!principal && !user.getUid().equals(incident.getString("responsableUid"))) throw new IllegalStateException("No eres el responsable.");
     String current=incident.getString("status");
     if("en_reparacion".equals(next) && !"asumida".equals(current)) throw new IllegalStateException("Debe estar asumida.");
     if("solucionada".equals(next) && !"en_reparacion".equals(current)) throw new IllegalStateException("Debe estar en reparación.");
     Map<String,Object> changes=new HashMap<>();
     changes.put("status",next);
     changes.put("observaciones",observations);
     changes.put("en_reparacion".equals(next)?"inicioReparacionAt":"solucionadaAt",FieldValue.serverTimestamp());
     tx.update(ref,changes);
     return null;
    }).addOnSuccessListener(unused -> result(true,"Estado actualizado."))
      .addOnFailureListener(e -> result(false,"No se pudo cambiar el estado. Comprueba los permisos y el estado actual."));
   }).addOnFailureListener(e -> result(false,"No se pudo verificar la autorización."));
  });
 }
}
