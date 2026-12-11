package es.riegocerca.maps;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;

/** Fase 5: envío de incidencias sin registro manual, mediante Auth anónimo. */
public final class ReganteIncidentBridge {
 private final Activity activity;
 private final WebView web;
 private final FirebaseAuth auth=FirebaseAuth.getInstance();
 private final FirebaseFirestore db=FirebaseFirestore.getInstance();
 private boolean sending=false;
 public ReganteIncidentBridge(Activity activity, WebView web){this.activity=activity;this.web=web;}
 private void result(boolean ok,String message){
  sending=false;
  activity.runOnUiThread(()->{
   try{JSONObject obj=new JSONObject();obj.put("ok",ok);obj.put("message",message);
    web.evaluateJavascript("window.CRNLDirectIncidentResult && window.CRNLDirectIncidentResult("+obj.toString()+")",null);
   }catch(Exception ignored){}
  });
 }
 @JavascriptInterface public void send(String json){
  activity.runOnUiThread(()->{
   if(sending)return;
   sending=true;
   try{
    JSONObject input=new JSONObject(json);
    String desc=input.optString("descripcion","").trim();
    String reporter=input.optString("comunicante","").trim();
    String phone=input.optString("telefono","").trim();
    String element=input.optString("elemento","").trim();
    String type=input.optString("tipo","").trim();
    String urgency=input.optString("urgencia","").trim();
    if(desc.length()<10||desc.length()>2000||reporter.length()<2||reporter.length()>120
       ||phone.length()>30||element.length()>180||type.length()>80||urgency.length()>40){
       result(false,"Revisa los datos de la incidencia.");return;
    }
    FirebaseUser current=auth.getCurrentUser();
    if(current!=null && current.isAnonymous()){save(current,desc,reporter,phone,element,type,urgency);return;}
    if(current!=null){result(false,"Cierra la sesión de administración antes de enviar como regante.");return;}
    auth.signInAnonymously().addOnSuccessListener(r->save(r.getUser(),desc,reporter,phone,element,type,urgency))
      .addOnFailureListener(e->result(false,"No se pudo establecer una sesión anónima."));
   }catch(Exception e){result(false,"Datos de incidencia no válidos.");}
  });
 }
 private void save(FirebaseUser user,String desc,String reporter,String phone,String element,String type,String urgency){
  if(user==null||!user.isAnonymous()){result(false,"No se pudo comprobar la sesión anónima.");return;}
  Map<String,Object> data=new HashMap<>();
  data.put("status","pendiente");data.put("createdAt",FieldValue.serverTimestamp());
  data.put("autorUid",user.getUid());data.put("elemento",element);
  data.put("descripcion",desc);data.put("comunicante",reporter);data.put("telefono",phone);
  data.put("tipo",type);data.put("urgencia",urgency);
  db.collection("incidencias").add(data).addOnSuccessListener(doc->result(true,"Incidencia enviada. Referencia: "+doc.getId()))
    .addOnFailureListener(e->result(false,"No se pudo guardar la incidencia en Firebase."));
 }
}
