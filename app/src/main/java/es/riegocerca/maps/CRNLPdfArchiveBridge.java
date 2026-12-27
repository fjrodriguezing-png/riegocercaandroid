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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** PDF individual de incidencia con tabla de estados y paginacion. */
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
   if(user==null||user.isAnonymous()){status("Inicia sesion como administrador.");return;}
   busy=true;shareToOneDrive=share;
   db.collection("admins").document(user.getUid()).get().addOnSuccessListener(admin->{
    String role=admin.getString("role");
    if(!Boolean.TRUE.equals(admin.getBoolean("active"))||!("admin".equals(role)||"principal".equals(role))){busy=false;status("Sin permisos de administracion.");return;}
    db.collection("incidencias").document(incidentId).get().addOnSuccessListener(incident->{
     if(!incident.exists()){busy=false;status("Incidencia no encontrada.");return;}
     db.collection("fotosIncidencias").document(incidentId).get().addOnSuccessListener(photo->prepare(incident,photo))
      .addOnFailureListener(e->{busy=false;status("No se pudo consultar la fotografia. No se ha archivado.");});
    }).addOnFailureListener(e->{busy=false;status("No se pudo consultar la incidencia.");});
   }).addOnFailureListener(e->{busy=false;status("No se pudo comprobar la autorizacion.");});
  });
 }
 private static String value(DocumentSnapshot doc,String key){Object v=doc.get(key);return v==null?"":String.valueOf(v);}
 private void prepare(DocumentSnapshot incident,DocumentSnapshot photo){
  new Thread(()->{
   try{
    String number=value(incident,"numero").trim().replace('/','-');
    if(!number.matches("[0-9]{4}-[0-9]{4,8}")){
     activity.runOnUiThread(()->{busy=false;status("La incidencia no tiene numeracion ANO-NUMERO valida.");});return;
    }
    byte[] bytes=buildPdf(incident,photo);
    String filename=number+".pdf";
    if(shareToOneDrive){
     if(Build.VERSION.SDK_INT<29){activity.runOnUiThread(()->{busy=false;status("Compartir PDF requiere Android 10 o posterior.");});return;}
     try{
      ContentValues values=new ContentValues();
      values.put(MediaStore.Downloads.DISPLAY_NAME,filename);
      values.put(MediaStore.Downloads.MIME_TYPE,"application/pdf");
      values.put(MediaStore.Downloads.RELATIVE_PATH,"Download/NovaLimiaCompartir");
      values.put(MediaStore.Downloads.IS_PENDING,1);
      Uri uri=activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
      if(uri==null)throw new Exception("No se pudo crear documento");
      try{
       try(OutputStream output=activity.getContentResolver().openOutputStream(uri)){
        if(output==null)throw new Exception("No se pudo escribir PDF");output.write(bytes);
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
        status("Elige OneDrive y confirma la carga. Copia temporal en Descargas/NovaLimiaCompartir.");
       }catch(Exception e){status("No se pudo abrir Compartir de Android.");}finally{busy=false;}
      });
     }catch(Exception e){activity.runOnUiThread(()->{busy=false;status("No se pudo preparar el PDF para compartir.");});}
     return;
    }
    pending=bytes;
    activity.runOnUiThread(()->{
     try{
      Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);
      i.setType("application/pdf");i.putExtra(Intent.EXTRA_TITLE,filename);
      activity.startActivityForResult(i,REQUEST_PDF);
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
  if(raw instanceof String){String s=((String)raw).trim();if(s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))return s.substring(8,10)+"/"+s.substring(5,7)+"/"+s.substring(0,4);return s;}
  return "Fecha no disponible";
 }
 private static Bitmap makeQr(String content)throws Exception{
  com.google.zxing.common.BitMatrix bits=new com.google.zxing.qrcode.QRCodeWriter().encode(content,com.google.zxing.BarcodeFormat.QR_CODE,320,320);
  Bitmap result=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888);
  for(int y=0;y<320;y++)for(int x=0;x<320;x++)result.setPixel(x,y,bits.get(x,y)?0xff000000:0xffffffff);
  return result;
 }
 private static List<String> wrap(String text,Paint p,float maxWidth){
  List<String> lines=new ArrayList<>();
  if(text==null||text.isEmpty()){lines.add("");return lines;}
  for(String paragraph:text.replace("\r","").split("\n",-1)){
   if(paragraph.isEmpty()){lines.add("");continue;}
   StringBuilder line=new StringBuilder();
   for(String word:paragraph.split("\\s+")){
    if(word.isEmpty())continue;
    if(line.length()>0&&p.measureText(line+" "+word)>maxWidth){lines.add(line.toString());line.setLength(0);}
    while(p.measureText(word)>maxWidth){int n=1;while(n<word.length()&&p.measureText(word.substring(0,n+1))<=maxWidth)n++;if(line.length()>0){lines.add(line.toString());line.setLength(0);}lines.add(word.substring(0,n));word=word.substring(n);}
    if(!word.isEmpty()){if(line.length()>0)line.append(' ');line.append(word);}
   }
   lines.add(line.toString());
  }
  return lines;
 }
 private static final class Pages{
  final PdfDocument doc=new PdfDocument();PdfDocument.Page page;Canvas canvas;final Paint paint=new Paint(3);int pageNo=0;float y;
  void next(){if(page!=null)doc.finishPage(page);page=doc.startPage(new PdfDocument.PageInfo.Builder(595,842,++pageNo).create());canvas=page.getCanvas();y=38;paint.setColor(0xff173e55);paint.setTextSize(9);paint.setFakeBoldText(false);canvas.drawText("NOVA LIMIA  |  INCIDENCIA",35,22,paint);}
  void space(float h){if(y+h>805)next();}
  void line(String s,float x,float maxWidth,float fontSize,boolean bold){paint.setTextSize(fontSize);paint.setFakeBoldText(bold);for(String part:wrap(s,paint,maxWidth)){space(fontSize+5);canvas.drawText(part,x,y,paint);y+=fontSize+5;}}
  void close(){if(page!=null)doc.finishPage(page);}
 }
 private byte[] buildPdf(DocumentSnapshot incident,DocumentSnapshot photo)throws Exception{
  Pages p=new Pages();Bitmap image=null;
  try{
   p.next();p.paint.setTextSize(19);p.paint.setFakeBoldText(true);p.canvas.drawText("NOVA LIMIA",35,45,p.paint);
   p.paint.setTextSize(15);p.canvas.drawText("FICHA DE INCIDENCIA",35,68,p.paint);
   p.paint.setTextSize(13);String num=value(incident,"numero");p.canvas.drawText(num,560-p.paint.measureText(num),68,p.paint);
   Bitmap qr=makeQr("novalimia://incidencia/"+incident.getId());
   try{p.canvas.drawBitmap(qr,null,new android.graphics.RectF(455,82,555,182),p.paint);}finally{qr.recycle();}
   p.y=98;
   String[][] rows={{"Numero",num},{"Referencia",incident.getId()},{"Fecha",readableDate(incident,"createdAt")},{"Elemento",value(incident,"elemento")},{"Estado",value(incident,"status")},{"Tipo",value(incident,"tipo")},{"Urgencia",value(incident,"urgencia")},{"Comunicante",value(incident,"comunicante")},{"Telefono",value(incident,"telefono")},{"Responsable",value(incident,"responsable")},{"Descripcion",value(incident,"descripcion")},{"Observaciones",value(incident,"observaciones")}};
   for(String[] row:rows){float width=p.pageNo==1&&p.y<188?405:520;p.line(row[0]+": "+row[1],35,width,11,false);}
   p.y+=12;p.line("SEGUIMIENTO DE ESTADOS",35,520,13,true);
   String[] titles={"ASUMIDA","EN REPARACION","SOLUCIONADA"};
   String[] dates={readableDate(incident,"asumidaAt"),readableDate(incident,"inicioReparacionAt"),readableDate(incident,"solucionadaAt")};
   String[] notes={value(incident,"asumidaNota"),value(incident,"inicioReparacionNota"),value(incident,"solucionadaNota")};
   float[] xs={92,248,404};float colW=150;
   p.space(26);p.paint.setTextSize(10);p.paint.setFakeBoldText(true);
   for(int i=0;i<3;i++)p.canvas.drawText(titles[i],xs[i]+3,p.y,p.paint);
   p.y+=18;
   p.line("FECHA",35,50,10,true);
   // Fechas y notas se dibujan como filas sincronizadas; si no caben se continua en pagina nueva.
   p.paint.setTextSize(9);p.paint.setFakeBoldText(false);
   List<String>[] dateLines=new List[3];int maxDate=1;
   for(int i=0;i<3;i++){dateLines[i]=wrap(dates[i],p.paint,colW-8);maxDate=Math.max(maxDate,dateLines[i].size());}
   float dateY=p.y-15;
   p.space(maxDate*13+10);
   for(int i=0;i<3;i++)for(int j=0;j<dateLines[i].size();j++)p.canvas.drawText(dateLines[i].get(j),xs[i]+3,p.y+j*13,p.paint);
   p.y+=maxDate*13+10;
   p.line("NOTAS",35,50,10,true);
   p.paint.setTextSize(9);p.paint.setFakeBoldText(false);
   List<String>[] noteLines=new List[3];int maxNotes=1;
   for(int i=0;i<3;i++){noteLines[i]=wrap(notes[i],p.paint,colW-8);maxNotes=Math.max(maxNotes,noteLines[i].size());}
   int offset=0;
   while(offset<maxNotes){if(p.y+13>800)p.next();int available=Math.max(1,(int)((800-p.y)/13));int count=Math.min(available,maxNotes-offset);
    for(int i=0;i<3;i++)for(int j=0;j<count;j++){int index=offset+j;if(index<noteLines[i].size())p.canvas.drawText(noteLines[i].get(index),xs[i]+3,p.y+j*13,p.paint);}
    p.y+=count*13+8;offset+=count;
   }
   p.y+=12;p.line("Fotografia:",35,520,11,true);
   String b64=photo.exists()?photo.getString("base64"):null;
   if(b64!=null&&b64.length()<=120000){byte[] data=Base64.decode(b64,Base64.DEFAULT);image=BitmapFactory.decodeByteArray(data,0,data.length());}
   if(image==null){p.line("Sin fotografia disponible",35,520,10,false);}else{
    float scale=Math.min(520f/image.getWidth(),650f/image.getHeight());float h=image.getHeight()*scale;float w=image.getWidth()*scale;
    p.space(h+10);p.canvas.drawBitmap(image,null,new android.graphics.RectF(35,p.y,35+w,p.y+h),p.paint);p.y+=h+10;
   }
   p.close();ByteArrayOutputStream out=new ByteArrayOutputStream();p.doc.writeTo(out);return out.toByteArray();
  }finally{if(image!=null)image.recycle();p.doc.close();}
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
