from pathlib import Path
import sys
if len(sys.argv)!=2:
 print('Uso: python aplicar_tabla_nova_limia.py CRNLPdfArchiveBridge.java');sys.exit(2)
p=Path(sys.argv[1]);s=p.read_text(encoding='utf-8')
assert 'class CRNLPdfArchiveBridge' in s and 'private byte[] buildPdf(' in s
assert 'String[][] rows=' in s and 'Fotografía:' in s and 'makeQr(' in s
assert 'CRNL_TABLA_ESTADOS_V1' not in s
marker=' private byte[] buildPdf(DocumentSnapshot incident,DocumentSnapshot photo)throws Exception{'
helper=''' // CRNL_TABLA_ESTADOS_V1: tabla de seguimiento sin inventar notas.
 private static String phaseNote(DocumentSnapshot doc,String key){
  Object raw=doc.get(key);return raw instanceof String?(String)raw:"";
 }
 private static void cellText(Canvas canvas,Paint paint,String text,float x,float y,float width,int maxLines){
  if(text==null||text.trim().isEmpty())return;
  String rest=text.replace('\\n',' ').trim();
  for(int i=0;i<maxLines&&!rest.isEmpty();i++){
   int end=rest.length();
   while(end>1&&paint.measureText(rest.substring(0,end))>width)end--;
   if(end<rest.length()){int space=rest.lastIndexOf(' ',end);if(space>0)end=space;}
   if(end<1)end=1;
   String line=rest.substring(0,end).trim();
   if(i==maxLines-1&&end<rest.length()){
    while(line.length()>1&&paint.measureText(line+"...")>width)line=line.substring(0,line.length()-1);
    line+="...";
   }
   canvas.drawText(line,x,y+i*14,paint);
   rest=rest.substring(end).trim();
  }
 }
 private static void statusTable(Canvas c,Paint p,DocumentSnapshot d,int top){
  final float left=80,right=560,col=(right-left)/3f;
  final int head=30,date=35,notes=100;
  int bottom=top+head+date+notes;
  p.setColor(0xff173e55);p.setTextSize(10);p.setFakeBoldText(true);
  String[] titles={"ASUMIDA","EN REPARACIÓN","SOLUCIONADA"};
  for(int i=0;i<3;i++)c.drawText(titles[i],left+i*col+8,top+20,p);
  p.setFakeBoldText(false);
  p.setStrokeWidth(1);
  for(int i=0;i<=3;i++){float x=left+i*col;c.drawLine(x,top,x,bottom,p);}
  for(int y:new int[]{top,top+head,top+head+date,bottom})c.drawLine(left,y,right,y,p);
  c.drawText("FECHA",35,top+head+22,p);
  c.drawText("NOTAS",35,top+head+date+22,p);
  String[] dates={readableDate(d,"asumidaAt"),readableDate(d,"inicioReparacionAt"),readableDate(d,"solucionadaAt")};
  // Estos campos son opcionales. No reutilizar observaciones generales como si fueran notas por fase.
  String[] notes={phaseNote(d,"asumidaNota"),phaseNote(d,"inicioReparacionNota"),phaseNote(d,"solucionadaNota")};
  for(int i=0;i<3;i++){
   float x=left+i*col+7;
   cellText(c,p,dates[i],x,top+head+20,col-14,2);
   cellText(c,p,notes[i],x,top+head+date+20,col-14,6);
  }
 }
'''
assert s.count(marker)==1;s=s.replace(marker,helper+marker)
s=s.replace('  int y=85;','  int y=190;')
s=s.replace('while(!text.isEmpty()&&y<500)', 'while(!text.isEmpty()&&y<420)')
old='''  y=Math.max(y+12,520);
  canvas.drawText("Fotografía:",35,y,paint);y+=12;'''
new='''  statusTable(canvas,paint,incident,430);
  y=615;
  canvas.drawText("Fotografía:",35,y,paint);y+=12;'''
assert s.count(old)==1;s=s.replace(old,new)
s=s.replace('230f/bmp.getHeight()', '175f/bmp.getHeight()')
out=p.with_name('CRNLPdfArchiveBridge_TABLA.java')
out.write_text(s,encoding='utf-8')
print('Archivo generado:',out)
