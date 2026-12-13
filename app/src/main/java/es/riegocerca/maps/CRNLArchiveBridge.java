package es.riegocerca.maps;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Exportación de incidencias cargadas: JSON. OneDrive mediante selector de documentos Android. */
public final class CRNLArchiveBridge {
 public static final int REQUEST_ARCHIVE=8427;
 private final Activity activity;
 private final WebView web;
 private byte[] pending;
 private String pendingName;
 public CRNLArchiveBridge(Activity activity,WebView web){this.activity=activity;this.web=web;}
 private void status(String text){
  activity.runOnUiThread(()->web.evaluateJavascript("window.CRNLArchiveResult && window.CRNLArchiveResult("+org.json.JSONObject.quote(text)+")",null));
 }
 @JavascriptInterface public void save(String mode,String json){
  activity.runOnUiThread(()->{
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null||user.isAnonymous()){status("Acceso de administración requerido.");return;}
   if(!"device".equals(mode)&&!"onedrive".equals(mode)){status("Destino incorrecto.");return;}
   if(json==null||json.length()>900000||json.length()<20){status("Archivo demasiado grande o vacío.");return;}
   try{
    org.json.JSONObject data=new org.json.JSONObject(json);
    if(!data.has("items")||data.getJSONArray("items").length()==0){status("No hay incidencias cargadas.");return;}
   }catch(Exception ex){status("Datos de exportación incorrectos.");return;}
   FirebaseFirestore.getInstance().collection("admins").document(user.getUid()).get()
    .addOnSuccessListener(doc->{
     String role=doc.getString("role");
     if(!Boolean.TRUE.equals(doc.getBoolean("active"))||!("admin".equals(role)||"principal".equals(role))){status("Sin permisos de administración.");return;}
     String filename="Nova_Limia_Incidencias_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date())+".json";
     byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
     if("device".equals(mode))saveDevice(filename,bytes);else chooseOneDrive(filename,bytes);
    }).addOnFailureListener(e->status("No se pudo comprobar la autorización."));
  });
 }
 private void saveDevice(String name,byte[] bytes){
  if(Build.VERSION.SDK_INT<29){chooseOneDrive(name,bytes);return;}
  try{
   ContentValues v=new ContentValues();v.put(MediaStore.Downloads.DISPLAY_NAME,name);
   v.put(MediaStore.Downloads.MIME_TYPE,"application/json");
   v.put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/NovaLimia");
   Uri uri=activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
   if(uri==null)throw new IllegalStateException("No se creó archivo");
   try(OutputStream os=activity.getContentResolver().openOutputStream(uri)){if(os==null)throw new IllegalStateException("No se pudo abrir");os.write(bytes);}
   status("Incidencias guardadas en Descargas/NovaLimia.");
  }catch(Exception e){status("No se pudo guardar en el dispositivo.");}
 }
 private void chooseOneDrive(String name,byte[] bytes){
  try{
   pending=bytes;pendingName=name;
   Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
   intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("application/json");
   intent.putExtra(Intent.EXTRA_TITLE,name);
   activity.startActivityForResult(intent,REQUEST_ARCHIVE);
   status("Selecciona OneDrive en el selector de Android y pulsa Guardar. Si no aparece, instala e inicia sesión en OneDrive.");
  }catch(Exception e){pending=null;status("No se pudo abrir el selector de archivos.");}
 }
 /** Llamar desde MainActivity.onActivityResult, sin eliminar su lógica existente. */
 public boolean onActivityResult(int requestCode,int resultCode,Intent data){
  if(requestCode!=REQUEST_ARCHIVE)return false;
  if(resultCode!=Activity.RESULT_OK||data==null||data.getData()==null){pending=null;status("Guardado cancelado.");return true;}
  if(pending==null){status("No hay datos pendientes.");return true;}
  try(OutputStream out=activity.getContentResolver().openOutputStream(data.getData())){
   if(out==null)throw new IllegalStateException("No se abrió destino");out.write(pending);
   status("Archivo de incidencias guardado en el destino seleccionado.");
  }catch(Exception e){status("No se pudo escribir el archivo.");}
  finally{pending=null;pendingName=null;}
  return true;
 }
}
