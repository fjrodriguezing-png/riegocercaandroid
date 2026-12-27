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
     if("en_reparacion".equals(next)) {
      changes.put("inicioReparacionAt",FieldValue.serverTimestamp());
      changes.put("inicioReparacionNota",observations);
     } else {
      changes.put("solucionadaAt",FieldValue.serverTimestamp());
      changes.put("solucionadaNota",observations);
     }
     tx.update(ref,changes);
     return null;
    }).addOnSuccessListener(unused -> result(true,"Estado actualizado."))
      .addOnFailureListener(e -> result(false,"No se pudo cambiar el estado. Comprueba los permisos y el estado actual."));
   }).addOnFailureListener(e -> result(false,"No se pudo verificar la autorización."));
  });
 }
 /** Edits an already solved incident; the original number and photo are untouched. */
 @JavascriptInterface public void editArchived(String id,String description,String observations,
                                              String reporter,String phone) {
  activity.runOnUiThread(() -> {
   if(id==null || id.isEmpty() || id.length()>180 || id.contains("/")) {
    result(false,"Identificador no válido.");return;
   }
   final String desc=description==null?"":description.trim();
   final String obs=observations==null?"":observations.trim();
   final String name=reporter==null?"":reporter.trim();
   final String tel=phone==null?"":phone.trim();
   if(desc.length()<10 || desc.length()>2000 || obs.length()>2000
       || name.length()<2 || name.length()>120 || tel.length()>30) {
    result(false,"Revisa las longitudes de descripción, observaciones, nombre y teléfono.");return;
   }
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null){result(false,"Inicia sesión.");return;}
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(adminDoc -> {
    String role=adminDoc.getString("role");
    if(!Boolean.TRUE.equals(adminDoc.getBoolean("active")) ||
       !("principal".equals(role)||"admin".equals(role))) {
     result(false,"Sin permisos de administración.");return;
    }
    DocumentReference ref=db.collection("incidencias").document(id);
    DocumentReference audit=db.collection("historialEdicionesIncidencias").document();
    db.runTransaction(tx -> {
     DocumentSnapshot incident=tx.get(ref);
     if(!incident.exists() || !"solucionada".equals(incident.getString("status")))
      throw new IllegalStateException("Solo se pueden editar incidencias solucionadas.");
     Map<String,Object> changes=new HashMap<>();
     changes.put("descripcion",desc);
     changes.put("observaciones",obs);
     changes.put("comunicante",name);
     changes.put("telefono",tel);
     changes.put("ultimaEdicionAt",FieldValue.serverTimestamp());
     changes.put("ultimaEdicionUid",user.getUid());
     Map<String,Object> history=new HashMap<>();
     history.put("incidenciaId",id);
     history.put("numero",incident.getString("numero")==null?"":incident.getString("numero"));
     history.put("editorUid",user.getUid());
     history.put("fecha",FieldValue.serverTimestamp());
     history.put("descripcionAnterior",incident.getString("descripcion")==null?"":incident.getString("descripcion"));
     history.put("observacionesAnteriores",incident.getString("observaciones")==null?"":incident.getString("observaciones"));
     history.put("comunicanteAnterior",incident.getString("comunicante")==null?"":incident.getString("comunicante"));
     history.put("telefonoAnterior",incident.getString("telefono")==null?"":incident.getString("telefono"));
     history.put("descripcionNueva",desc);
     history.put("observacionesNuevas",obs);
     history.put("comunicanteNuevo",name);
     history.put("telefonoNuevo",tel);
     tx.update(ref,changes);
     tx.set(audit,history);
     return null;
    }).addOnSuccessListener(unused -> result(true,"Incidencia actualizada. Genera de nuevo el PDF."))
      .addOnFailureListener(e -> result(false,"No se pudo guardar la edición. Comprueba permisos y estado."));
   }).addOnFailureListener(e -> result(false,"No se pudo comprobar la autorización."));
  });
 }
 /** Reabre una incidencia solucionada, conservando la fecha y el historial. */
 @JavascriptInterface public void reopenArchived(String id,String date,String note) {
  activity.runOnUiThread(() -> {
   if(id==null || id.isEmpty() || id.length()>180 || id.contains("/")) { result(false,"Identificador no válido.");return; }
   final String d=date==null?"":date.trim(), n=note==null?"":note.trim();
   if(!d.matches("\\d{4}-\\d{2}-\\d{2}") || n.isEmpty() || n.length()>2000) { result(false,"Indica fecha y nota (máximo 2000 caracteres).");return; }
   try { java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT); fmt.setLenient(false);fmt.parse(d); } catch(Exception e) { result(false,"Fecha no válida.");return; }
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null){result(false,"Inicia sesión.");return;}
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(adminDoc -> {
    if(!Boolean.TRUE.equals(adminDoc.getBoolean("active")) || !"principal".equals(adminDoc.getString("role"))) {
     result(false,"Solo el administrador principal puede reabrir incidencias.");return;
    }
    DocumentReference ref=db.collection("incidencias").document(id);
    DocumentReference audit=db.collection("historialEstadosIncidencias").document();
    db.runTransaction(tx -> {
     DocumentSnapshot incident=tx.get(ref);
     if(!incident.exists() || !"solucionada".equals(incident.getString("status"))) throw new IllegalStateException("La incidencia no está solucionada.");
     Map<String,Object> changes=new HashMap<>();
     changes.put("status","en_reparacion");
     changes.put("ultimoCambioEstadoAt",FieldValue.serverTimestamp());
     changes.put("ultimoCambioEstadoFecha",d);
     changes.put("ultimoCambioEstadoNota",n);
     changes.put("ultimoCambioEstadoUid",user.getUid());
     Map<String,Object> history=new HashMap<>();
     history.put("incidenciaId",id);history.put("estadoAnterior","solucionada");history.put("estadoNuevo","en_reparacion");
     history.put("fechaIndicada",d);history.put("nota",n);history.put("editorUid",user.getUid());
     history.put("registradoAt",FieldValue.serverTimestamp());
     tx.update(ref,changes);tx.set(audit,history);return null;
    }).addOnSuccessListener(v -> result(true,"Incidencia reabierta. Actualiza la bandeja."))
      .addOnFailureListener(e -> result(false,"No se pudo reabrir. Revisa las reglas de Firestore."));
   }).addOnFailureListener(e -> result(false,"No se pudo comprobar la autorización."));
  });
 }
}
