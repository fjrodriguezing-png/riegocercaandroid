package es.riegocerca.maps;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Prototipo: PDF individual autorizado con fotografía, sin cambiar datos Firestore. */
public final class CRNLPdfArchiveBridge {
 public static final int REQUEST_PDF = 8431;
 private final Activity activity;
 private final WebView web;
 private final FirebaseFirestore db = FirebaseFirestore.getInstance();
 private byte[] pending;
 private boolean busy;
 public CRNLPdfArchiveBridge(Activity activity, WebView web) {this.activity=activity;this.web=web;}
 private void status(String text) {activity.runOnUiThread(()->web.evaluateJavascript("window.CRNLPdfArchiveResult && window.CRNLPdfArchiveResult("+JSONObject.quote(text)+")",null));}
 @JavascriptInterface public void export(String incidentId) {
  activity.runOnUiThread(()->{
   if(busy){status("Hay un archivado en curso.");return;}
   if(incidentId==null||!incidentId.matches("[A-Za-z0-9]{1,100}")){status("Referencia incorrecta.");return;}
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null||user.isAnonymous()){status("Inicia sesión como administrador.");return;}
   busy=true;
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(admin->{
    String role=admin.getString("role");
    if(!Boolean.TRUE.equals(admin.getBoolean("active"))||!("admin".equals(role)||"principal".equals(role))){busy=false;status("Sin permisos de administración.");return;}
    db.collection("incidencias").document(incidentId).get().addOnSuccessListener(incident->{
     if(!incident.exists()){busy=false;status("Incidencia no encontrada.");return;}
     db.collection("fotosIncidencias").document(incidentId).get().addOnSuccessListener(photo->prepare(incident,photo))
      .addOnFailureListener(e->{busy=false;status("No se pudo consultar la fotografía. No se ha archivado.");});
    }).addOnFailureListener(e->{busy=false;status("No se pudo consultar la incidencia.");});
   }).addOnFailureListener(e->{busy=false;status("No se pudo comprobar la autorización.");});
  });
 }
 private static String value(DocumentSnapshot doc,String key){Object v=doc.get(key);return v==null?"":String.valueOf(v);}
 private void prepare(DocumentSnapshot incident,DocumentSnapshot photo){
  new Thread(()->{
   try{
    String number=value(incident,"numero").trim().replace('/', '-');
    if(!number.matches("[0-9]{4}-[0-9]{4,8}")){
     activity.runOnUiThread(()->{busy=false;status("La incidencia no tiene numeración AÑO-NÚMERO válida. No se generó un PDF con nombre incorrecto.");});
     return;
    }
    byte[] pdf=buildPdf(incident,photo);
    String filename=number+".pdf";
    pending=pdf;
    activity.runOnUiThread(()->{
     try{
      Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
      i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/pdf");
      i.putExtra(Intent.EXTRA_TITLE,filename);
      activity.startActivityForResult(i,REQUEST_PDF);
      status("Elige Dispositivo u OneDrive en el selector de Android.");
     }catch(Exception e){pending=null;busy=false;status("No se pudo abrir el selector de guardado.");}
    });
   }catch(Exception e){activity.runOnUiThread(()->{busy=false;status("No se pudo generar el PDF.");});}
  }).start();
 }
 private byte[] buildPdf(DocumentSnapshot incident,DocumentSnapshot photo)throws Exception{
  PdfDocument pdf=new PdfDocument();
  PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(595,842,1).create());
  Canvas canvas=page.getCanvas();Paint paint=new Paint(3);paint.setColor(0xff173e55);
  paint.setTextSize(19);paint.setFakeBoldText(true);canvas.drawText("NOVA LIMIA - FICHA DE INCIDENCIA",35,48,paint);
  paint.setTextSize(11);paint.setFakeBoldText(false);
  int y=85;
  String[][] rows={{"Número",value(incident,"numero").replace('/', '-')},{"Referencia",incident.getId()},
   {"Fecha",value(incident,"createdAt")},{"Elemento",value(incident,"elemento")},
   {"Estado",value(incident,"status")},{"Tipo",value(incident,"tipo")},
   {"Urgencia",value(incident,"urgencia")},{"Comunicante",value(incident,"comunicante")},
   {"Teléfono",value(incident,"telefono")},{"Responsable",value(incident,"responsable")},
   {"Descripción",value(incident,"descripcion")},{"Observaciones",value(incident,"observaciones")}};
  for(String[] row:rows){
   String text=row[0]+": "+row[1];
   while(!text.isEmpty()&&y<500){
    int n=Math.min(text.length(),85);int cut=n;
    if(n<text.length()){int space=text.lastIndexOf(' ',n);if(space>15)cut=space;}
    canvas.drawText(text.substring(0,cut),35,y,paint);y+=17;
    text=text.substring(cut).trim();
   }
  }
  y=Math.max(y+12,520);
  canvas.drawText("Fotografía:",35,y,paint);y+=12;
  String b64=photo.exists()?photo.getString("base64"):null;
  if(b64!=null&&b64.length()<=120000){
   byte[] data=Base64.decode(b64,Base64.DEFAULT);
   Bitmap bmp=BitmapFactory.decodeByteArray(data,0,data.length);
   if(bmp!=null){float scale=Math.min(520f/bmp.getWidth(),230f/bmp.getHeight());
    canvas.drawBitmap(bmp,null,new android.graphics.RectF(35,y,35+bmp.getWidth()*scale,y+bmp.getHeight()*scale),paint);bmp.recycle();}
   else canvas.drawText("Imagen no disponible",35,y+20,paint);
  }else canvas.drawText("Sin fotografía",35,y+20,paint);
  pdf.finishPage(page);ByteArrayOutputStream out=new ByteArrayOutputStream();
  pdf.writeTo(out);pdf.close();return out.toByteArray();
 }
 public boolean onActivityResult(int code,int resultCode,Intent data){
  if(code!=REQUEST_PDF)return false;
  if(resultCode!=Activity.RESULT_OK||data==null||data.getData()==null||pending==null){pending=null;busy=false;status("Archivado cancelado.");return true;}
  byte[] bytes=pending;pending=null;
  new Thread(()->{
   try(OutputStream out=activity.getContentResolver().openOutputStream(data.getData())){
    if(out==null)throw new Exception("Sin destino");out.write(bytes);out.flush();status("PDF individual guardado correctamente.");
   }catch(Exception e){status("Error al guardar PDF.");}
   finally{activity.runOnUiThread(()->busy=false);}
  }).start();return true;
 }
}
