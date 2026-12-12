package es.riegocerca.maps;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;

/** Fase 6: una fotografia JPEG comprimida por incidencia, en Firestore Spark. */
public final class CRNLPhotoBridge {
 private final Activity activity;
 private final WebView web;
 private final FirebaseFirestore db=FirebaseFirestore.getInstance();
 public CRNLPhotoBridge(Activity activity, WebView web){this.activity=activity;this.web=web;}
 private void callback(String name,boolean ok,String message,String image){
  activity.runOnUiThread(()->{
   try{
    JSONObject obj=new JSONObject();obj.put("ok",ok);obj.put("message",message);
    if(image!=null)obj.put("image",image);
    web.evaluateJavascript("window."+name+" && window."+name+"("+obj.toString()+")",null);
   }catch(Exception ignored){}
  });
 }
 @JavascriptInterface public void upload(String id,String base64){
  activity.runOnUiThread(()->{
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null||!user.isAnonymous()){callback("CRNLPhotoUploadResult",false,"Se necesita la sesion anonima del regante.",null);return;}
   if(id==null||!id.matches("[A-Za-z0-9]{1,100}")||base64==null||base64.length()>120000||base64.length()<100||!base64.matches("[A-Za-z0-9+/]+={0,2}")){
    callback("CRNLPhotoUploadResult",false,"Fotografia o referencia no valida.",null);return;
   }
   Map<String,Object> data=new HashMap<>();
   data.put("autorUid",user.getUid());data.put("incidenciaId",id);
   data.put("mime","image/jpeg");data.put("base64",base64);
   db.collection("fotosIncidencias").document(id).set(data)
    .addOnSuccessListener(unused->callback("CRNLPhotoUploadResult",true,"Fotografia guardada.",null))
    .addOnFailureListener(e->callback("CRNLPhotoUploadResult",false,"No se pudo guardar la fotografia.",null));
  });
 }
 @JavascriptInterface public void load(String id){
  activity.runOnUiThread(()->{
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null||user.isAnonymous()||id==null||!id.matches("[A-Za-z0-9]{1,100}")){
    callback("CRNLPhotoLoadResult",false,"Acceso no autorizado o referencia incorrecta.",null);return;
   }
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(admin->{
    String role=admin.getString("role");
    if(!Boolean.TRUE.equals(admin.getBoolean("active"))||!("admin".equals(role)||"principal".equals(role))){
     callback("CRNLPhotoLoadResult",false,"No autorizado.",null);return;
    }
    db.collection("fotosIncidencias").document(id).get().addOnSuccessListener(doc->{
     if(!doc.exists()){callback("CRNLPhotoLoadResult",false,"Esta incidencia no tiene fotografia.",null);return;}
     callback("CRNLPhotoLoadResult",true,"Fotografia disponible.",doc.getString("base64"));
    }).addOnFailureListener(e->callback("CRNLPhotoLoadResult",false,"No se pudo consultar la fotografia.",null));
   }).addOnFailureListener(e->callback("CRNLPhotoLoadResult",false,"No se pudo comprobar la autorizacion.",null));
  });
 }
}
