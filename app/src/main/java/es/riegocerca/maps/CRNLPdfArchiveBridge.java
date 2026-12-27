package es.riegocerca.maps;

import android.app.Activity;
import android.content.Intent;
import android.content.ContentValues;
import android.os.Build;
import android.provider.MediaStore;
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

public final class CRNLPdfArchiveBridge {
 public static final int REQUEST_PDF=8431;
 private final Activity activity;
 private final WebView web;
 private final FirebaseFirestore db=FirebaseFirestore.getInstance();
 private byte[] pending;
 private boolean busy;
 private boolean shareToOneDrive;
 public CRNLPdfArchiveBridge(Activity activity,WebView web){this.activity=activity;this.web=web;}
 private void status(String text){activity.runOnUiThread(()->web.evaluateJavascript("window.CRNLPdfArchiveResult && window.CRNLPdfArchiveResult("+JSONObject.quote(text)+")",null));}
 @JavascriptInterface public void export(String incidentId){startExport(incidentId,false);}
 @JavascriptInterface public void sharePdf(String incidentId){startExport(incidentId,true);}
 private void startExport(String incidentId,boolean share){
  activity.runOnUiThread(()->{
   if(busy){status("Hay un archivado en curso.");return;}
   if(incidentId==null||!incidentId.matches("[A-Za-z0-9]{1,100}")){status("Referencia incorrecta.");return;}
   FirebaseUser user=FirebaseAuth.getInstance().getCurrentUser();
   if(user==null||user.isAnonymous()){status("Inicia sesión como administrador.");return;}
   busy=true;shareToOneDrive=share;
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
    String number=value(incident,"numero").trim().replace('/','-');
    if(!number.matches("[0-9]{4}-[0-9]{4,8}")){
     activity.runOnUiThread(()->{busy=false;status("La incidencia no tiene numeración AÑO-NÚMERO válida. No se generó un PDF con nombre incorrecto.");});return;
    }
    byte[] pdf=buildPdf(incident,photo);
    String filename=number+".pdf";
    if(shareToOneDrive){
     if(Build.VERSION.SDK_INT<29){activity.runOnUiThread(()->{busy=false;status("Compartir PDF requiere Android 10 o posterior en esta versión.");});return;}
     try{
      ContentValues values=new ContentValues();
      values.put(MediaStore.Downloads.DISPLAY_NAME,filename);
      values.put(MediaStore.Downloads.MIME_TYPE,"application/pdf");
      values.put(MediaStore.Downloads.RELATIVE_PATH,"Download/NovaLimiaCompartir");
      values.put(MediaStore.Downloads.IS_PENDING,1);
      Uri uri=activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
      if(uri==null)throw new Exception("No se pudo crear el documento temporal");
      try{
       try(OutputStream output=activity.getContentResolver().openOutputStream(uri)){
        if(output==null)throw new Exception("No se pudo escribir el PDF");output.write(pdf);
       }
       ContentValues ready=new ContentValues();ready.put(MediaStore.Downloads.IS_PENDING,0);
       activity.getContentResolver().update(uri,ready,null,null);
      }catch(Exception e){activity.getContentResolver().delete(uri,null,null);throw e;}
      activity.runOnUiThread(()->{
       try{
        Intent send=new Intent(Intent.ACTION_SEND);send.setType("application/pdf");
        send.putExtra(Intent.EXTRA_STREAM,uri);
        send.setClipData(android.content.ClipData.newUri(activity.getContentResolver(),filename,uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(Intent.createChooser(send,"Compartir PDF con OneDrive"));
        status("Elige OneDrive y confirma allí la carga del PDF. Se conserva una copia temporal en Descargas/NovaLimiaCompartir.");
       }catch(Exception e){status("No se pudo abrir Compartir de Android.");}finally{busy=false;}
      });
     }catch(Exception e){activity.runOnUiThread(()->{busy=false;status("No se pudo preparar el PDF para compartir.");});}
     return;
    }
    pending=pdf;
    activity.runOnUiThread(()->{
     try{
      Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/pdf");
      i.putExtra(Intent.EXTRA_TITLE,filename);activity.startActivityForResult(i,REQUEST_PDF);
      status("Elige Dispositivo u OneDrive en el selector de Android.");
     }catch(Exception e){pending=null;busy=false;status("No se pudo abrir el selector de guardado.");}
    });
   }catch(Exception e){activity.runOnUiThread(()->{busy=false;status("No se pudo generar el PDF.");});}
  }).start();
 }
 private static String readableDate(DocumentSnapshot doc,String key){
  Object raw=doc.get(key);if(raw==null)return "";
  java.util.Date date=null;
  if(raw instanceof com.google.firebase.Timestamp)date=((com.google.firebase.Timestamp)raw).toDate();
  else if(raw instanceof java.util.Date)date=(java.util.Date)raw;
  if(date!=null){java.text.SimpleDateFormat fmt=new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",Locale.forLanguageTag("es-ES"));fmt.setTimeZone(java.util.TimeZone.getTimeZone("Europe/Madrid"));return fmt.format(date);}
  if(raw instanceof String){String text=((String)raw).trim();if(text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))return text.substring(8,10)+"/"+text.substring(5,7)+"/"+text.substring(0,4);return text;}
  return "Fecha no disponible";
 }
 private static Bitmap makeQr(String content)throws Exception{
  com.google.zxing.common.BitMatrix bits=new com.google.zxing.qrcode.QRCodeWriter().encode(content,com.google.zxing.BarcodeFormat.QR_CODE,320,320);
  Bitmap result=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888);
  for(int y=0;y<320;y++)for(int x=0;x<320;x++)result.setPixel(x,y,bits.get(x,y)?0xff000000:0xffffffff);
  return result;
 }
 private static String phaseNote(DocumentSnapshot doc,String key){Object raw=doc.get(key);return raw instanceof String?(String)raw:"";}
 private static void cellText(Canvas canvas,Paint paint,String text,float x,float y,float width,int maxLines){
  if(text==null||text.trim().isEmpty())return;
  String rest=text.replace('\n',' ').trim();
  for(int i=0;i<maxLines&&!rest.isEmpty();i++){
   int end=rest.length();while(end>1&&paint.measureText(rest.substring(0,end))>width)end--;
   if(end<rest.length()){int space=rest.lastIndexOf(' ',end);if(space>0)end=space;}
   if(end<1)end=1;
   String line=rest.substring(0,end).trim();
   if(i==maxLines-1&&end<rest.length()){
    while(line.length()>1&&paint.measureText(line+"...")>width)line=line.substring(0,line.length()-1);
    line+="...";
   }
   canvas.drawText(line,x,y+i*13,paint);rest=rest.substring(end).trim();
  }
 }
 private static void statusTable(Canvas c,Paint p,DocumentSnapshot d,int top){
  final float left=80,right=560,col=(right-left)/3f;
  final int head=30,date=35,notes=100,bottom=top+head+date+notes;
  p.setColor(0xff173e55);p.setTextSize(10);p.setFakeBoldText(true);
  String[] titles={"ASUMIDA","EN REPARACIÓN","SOLUCIONADA"};
  for(int i=0;i<3;i++)c.drawText(titles[i],left+i*col+8,top+20,p);
  p.setFakeBoldText(false);p.setStrokeWidth(1);
  for(int i=0;i<=3;i++){float x=left+i*col;c.drawLine(x,top,x,bottom,p);}
  for(int y:new int[]{top,top+head,top+head+date,bottom})c.drawLine(left,y,right,y,p);
  c.drawText("FECHA",35,top+head+22,p);c.drawText("NOTAS",35,top+head+date+22,p);
  String[] dates={readableDate(d,"asumidaAt"),readableDate(d,"inicioReparacionAt"),readableDate(d,"solucionadaAt")};
  String[] notesText={phaseNote(d,"asumidaNota"),phaseNote(d,"inicioReparacionNota"),phaseNote(d,"solucionadaNota")};
  for(int i=0;i<3;i++){
   float x=left+i*col+7;
   cellText(c,p,dates[i],x,top+head+20,col-14,2);
   cellText(c,p,notesText[i],x,top+head+date+20,col-14,6);
  }
 }
 private byte[] buildPdf(DocumentSnapshot incident,DocumentSnapshot photo)throws Exception{
  PdfDocument pdf=new PdfDocument();
  PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(595,842,1).create());
  Canvas canvas=page.getCanvas();Paint paint=new Paint(3);paint.setColor(0xff173e55);
  paint.setTextSize(19);paint.setFakeBoldText(true);canvas.drawText("NOVA LIMIA",35,42,paint);
  paint.setTextSize(15);canvas.drawText("FICHA DE INCIDENCIA",35,65,paint);
  String visibleNumber=value(incident,"numero").trim();paint.setTextSize(14);
  if(!visibleNumber.isEmpty()){float width=paint.measureText(visibleNumber);canvas.drawText(visibleNumber,560-width,65,paint);}
  String qrTarget="novalimia://incidencia/"+incident.getId();Bitmap qr=makeQr(qrTarget);
  canvas.drawBitmap(qr,null,new android.graphics.RectF(455,75,555,175),paint);qr.recycle();
  paint.setTextSize(11);paint.setFakeBoldText(false);
  int y=190;
  String[][] rows={{"Número",value(incident,"numero")},{"Referencia",incident.getId()},
   {"Fecha",readableDate(incident,"createdAt")},{"Elemento",value(incident,"elemento")},
   {"Estado",value(incident,"status")},{"Tipo",value(incident,"tipo")},
   {"Urgencia",value(incident,"urgencia")},{"Comunicante",value(incident,"comunicante")},
   {"Teléfono",value(incident,"telefono")},{"Responsable",value(incident,"responsable")},
   {"Descripción",value(incident,"descripcion")},{"Observaciones",value(incident,"observaciones")}};
  for(String[] row:rows){
   String text=row[0]+": "+row[1];
   while(!text.isEmpty()&&y<420){
    int n=Math.min(text.length(),85),cut=n;
    if(n<text.length()){int space=text.lastIndexOf(' ',n);if(space>15)cut=space;}
    canvas.drawText(text.substring(0,cut),35,y,paint);y+=17;text=text.substring(cut).trim();
   }
  }
  statusTable(canvas,paint,incident,430);
  y=615;canvas.drawText("Fotografía:",35,y,paint);y+=12;
  String b64=photo.exists()?photo.getString("base64"):null;
  if(b64!=null&&b64.length()<=120000){
   byte[] data=Base64.decode(b64,Base64.DEFAULT);
   Bitmap bmp=BitmapFactory.decodeByteArray(data,0,data.length);
   if(bmp!=null){float scale=Math.min(520f/bmp.getWidth(),175f/bmp.getHeight());
    canvas.drawBitmap(bmp,null,new android.graphics.RectF(35,y,35+bmp.getWidth()*scale,y+bmp.getHeight()*scale),paint);bmp.recycle();}
   else canvas.drawText("Imagen no disponible",35,y+20,paint);
  }else canvas.drawText("Sin fotografía",35,y+20,paint);
  pdf.finishPage(page);ByteArrayOutputStream out=new ByteArrayOutputStream();pdf.writeTo(out);pdf.close();return out.toByteArray();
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
