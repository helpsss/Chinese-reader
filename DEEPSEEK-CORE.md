```kotlin
package com.eoghan.chinesereader

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class Entry(val simp:String,val trad:String,val pinyin:String,val defs:String)
data class Book(val id:String,val title:String,var pos:Int=0,val url:String="",val next:String="",val prev:String="")
data class Saved(val word:String,val pinyin:String,val defs:String,val sentence:String)
data class Chapter(val bookTitle:String,val chapterTitle:String,val text:String,val next:String,val prev:String,val paywall:Boolean=false)
data class Site(val cn:String,val en:String,val desc:String,val url:String,val group:String)

val Sites=listOf(
 Site("起点","Qidian","Male web novels","https://www.qidian.com","Popular"),
 Site("晋江","JJWXC","Danmei & romance","https://www.jjwxc.net","Popular"),
 Site("纵横","Zongheng","Web novels","https://www.zongheng.com","Popular"),
 Site("17K","17K","Web novels","https://www.17k.com","Popular"),
 Site("番茄","Fanqie","Free novels","https://fanqienovel.com","Popular"),
 Site("七猫","Qimao","Free novels","https://www.qimao.com","Popular"),
 Site("飞卢","Feilu","Web novels","https://b.faloo.com","Popular"),
 Site("潇湘","Xiaoxiang","Female novels","https://www.xxsy.net","Female"),
 Site("红袖","Hongxiu","Female novels","https://www.hongxiu.com","Female"),
 Site("磨铁","Motie","Web novels","https://www.motie.com","Popular"),
 Site("SF轻小说","SFACG","Light novels","https://book.sfacg.com","Light"),
 Site("豆瓣","Douban","Reading","https://book.douban.com","Classic"),
 Site("微信读书","WeRead","Digital library","https://weread.qq.com","Classic"),
 Site("维基文库","Wikisource","Public domain","https://zh.wikisource.org","Classic"),
 Site("中国哲学书","ctext","Classics","https://ctext.org","Classic"),
 Site("古诗文网","Gushiwen","Poetry","https://www.gushiwen.cn","Classic")
)

object Dict{
 val map:MutableMap<String,Entry> = HashMap()
 @Volatile var ready:Boolean = false
 private val pinyinCache = HashMap<String,String>()
 fun load(ctx:Context){ if(ready)return
  try{ val gz=ctx.assets.open("cedict.dat"); val br=BufferedReader(InputStreamReader(GZIPInputStream(gz),"UTF-8"))
   br.forEachLine{ line-> val p=line.split('\t'); if(p.size>=4){
    val s=p[0]; val e=Entry(s,p[1],p[2],p[3])
    map[s]=e; if(p[1]!=s && p[1].isNotEmpty()) map.putIfAbsent(p[1],e)
   }}
   br.close()
  }catch(e:Exception){}
  ready=true
 }
 private val cjkChar=Regex("[\\u3400-\\u9fff\\uf900-\\ufaff]")
 fun segment(text:String):List<String>{
  val res=mutableListOf<String>(); var i=0
  while(i<text.length){
   var matched=false
   for(len in minOf(6,text.length-i) downTo 1){
    val sub=text.substring(i,i+len)
    if(map.containsKey(sub)){ res.add(sub); i+=len; matched=true; break }
   }
   if(!matched){
    val ch=text[i]
    if(cjkChar.matches(ch.toString())){
     res.add(ch.toString()); i++
    }else{
     var j=i+1
     while(j<text.length && !cjkChar.matches(text[j].toString())){
      var m=false
      for(len in minOf(6,text.length-j) downTo 1){
       if(map.containsKey(text.substring(j,j+len))){ m=true; break }
      }
      if(m) break
      j++
     }
     res.add(text.substring(i,j)); i=j
    }
   }
  }
  return res
 }
}

fun pinyinMarks(numbered:String):String{
 val sb=StringBuilder()
 for(tok in numbered.split(" ")){ if(tok.isEmpty()){sb.append(' ');continue}
  val m=Regex("^([a-zA-ZüÜ]+)([1-5])$").find(tok)
  if(m==null){ sb.append(tok).append(' '); continue }
  val base=m.groupValues[1]; val tone=m.groupValues[2].toInt()
  sb.append(applyTone(base,tone)).append(' ')
 }
 return sb.toString().trim()
}
private fun applyTone(s:String,tone:Int):String{
 if(tone==5)return s
 val vowels="aeiouüAEIOUÜ"
 val marks=when(tone){
  1->mapOf('a' to 'ā','e' to 'ē','i' to 'ī','o' to 'ō','u' to 'ū','ü' to 'ǖ','A' to 'Ā','E' to 'Ē','I' to 'Ī','O' to 'Ō','U' to 'Ū','Ü' to 'Ǖ')
  2->mapOf('a' to 'á','e' to 'é','i' to 'í','o' to 'ó','u' to 'ú','ü' to 'ǘ','A' to 'Á','E' to 'É','I' to 'Í','O' to 'Ó','U' to 'Ú','Ü' to 'Ǘ')
  3->mapOf('a' to 'ǎ','e' to 'ě','i' to 'ǐ','o' to 'ǒ','u' to 'ǔ','ü' to 'ǚ','A' to 'Ǎ','E' to 'Ě','I' to 'Ǐ','O' to 'Ǒ','U' to 'Ǔ','Ü' to 'Ǚ')
  4->mapOf('a' to 'à','e' to 'è','i' to 'ì','o' to 'ò','u' to 'ù','ü' to 'ǜ','A' to 'À','E' to 'È','I' to 'Ì','O' to 'Ò','U' to 'Ù','Ü' to 'Ǜ')
  else->return s
 }
 val chars=s.toCharArray()
 var idx=-1
 for(i in chars.indices){ if(chars[i] in "aeiouAEIOUüÜ" && chars[i] != 'ü' && chars[i] != 'Ü'){ if(chars[i] in "aeiouAEIOU"){ idx=i; if(chars[i].lowercaseChar()=='a'||chars[i].lowercaseChar()=='e') break } } }
 if(idx<0){ for(i in chars.indices){ if(chars[i]=='ü'||chars[i]=='Ü'){ idx=i; break } } }
 if(idx<0)return s
 marks[chars[idx]]?.let{ chars[idx]=it }
 return String(chars)
}

fun sentenceAt(paragraph:String, token:String):String{
 val pos=paragraph.indexOf(token)
 if(pos<0)return paragraph.trim()
 var s=pos; while(s>0 && "。！？\n".indexOf(paragraph[s-1])<0)s--
 var e=pos+token.length; while(e<paragraph.length && "。！？\n".indexOf(paragraph[e])<0)e++
 if(e<paragraph.length)e++
 return paragraph.substring(s,e).trim()
}

class Store(ctx:Context){
 private val prefs=ctx.getSharedPreferences("reader",Context.MODE_PRIVATE)
 private val dir=File(ctx.filesDir,"books").apply{mkdirs()}
 var dark:Boolean
  get()=prefs.getBoolean("dark",false)
  set(v){prefs.edit().putBoolean("dark",v).apply()}
 var pinyin:Boolean
  get()=prefs.getBoolean("pinyin",true)
  set(v){prefs.edit().putBoolean("pinyin",v).apply()}
 var taps:Int
  get()=prefs.getInt("taps",0)
  set(v){prefs.edit().putInt("taps",v).apply()}
 var font:Float
  get()=prefs.getFloat("font",18f)
  set(v){prefs.edit().putFloat("font",v).apply()}
 private val savedPref:String
  get()=prefs.getString("saved","[]")?:"[]"
 fun books():MutableList<Book>{ val s=prefs.getString("books","[]")?:"[]"
  val out=mutableListOf<Book>()
  try{ val arr=org.json.JSONArray(s)
   for(i in 0 until arr.length()){ val o=arr.getJSONObject(i)
    out.add(Book(o.getString("id"),o.getString("title"),o.optInt("pos",0),o.optString("url",""),o.optString("next",""),o.optString("prev","")))
   }
  }catch(e:Exception){}
  return out
 }
 fun saveBooks(l:List<Book>){ val arr=org.json.JSONArray()
  for(b in l){ val o=org.json.JSONObject(); o.put("id",b.id); o.put("title",b.title); o.put("pos",b.pos)
   o.put("url",b.url); o.put("next",b.next); o.put("prev",b.prev); arr.put(o) }
  prefs.edit().putString("books",arr.toString()).apply()
 }
 fun addBook(title:String,text:String,url:String="",next:String="",prev:String=""):Book{
  val id=System.currentTimeMillis().toString(); val f=File(dir,"$id.txt"); f.writeText(text)
  val b=Book(id,title,0,url,next,prev); val l=books().toMutableList(); l.add(b); saveBooks(l); return b
 }
 fun text(b:Book):String{ val f=File(dir,"${b.id}.txt"); return if(f.exists())f.readText() else "" }
 fun delete(b:Book){ val f=File(dir,"${b.id}.txt"); if(f.exists())f.delete(); saveBooks(books().filter{it.id!=b.id}) }
 fun saved():MutableList<Saved>{ val out=mutableListOf<Saved>()
  try{ val arr=org.json.JSONArray(savedPref)
   for(i in 0 until arr.length()){ val o=arr.getJSONObject(i)
    out.add(Saved(o.getString("word"),o.getString("pinyin"),o.getString("defs"),o.getString("sentence")))
   }
  }catch(e:Exception){}
  return out
 }
 fun saveWords(l:List<Saved>){ val arr=org.json.JSONArray()
  for(s in l){ val o=org.json.JSONObject(); o.put("word",s.word); o.put("pinyin",s.pinyin); o.put("defs",s.defs); o.put("sentence",s.sentence); arr.put(o) }
  prefs.edit().putString("saved",arr.toString()).apply()
 }
}

private const val UA="Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
private val JUNK=Regex("客户端|搜标签|搜角色|登录|注册|上一章|下一章|目录|加入书架|推荐票|月票|下载|搜索|标签")
private val NAVRX=Regex("nav|menu|header|footer|sidebar|comment|share|recommend|breadcrumb|pagination|advert|popup|login|toolbar|banner|author-say|app-download")
private val CJK=Regex("[\\u4e00-\\u9fff]")
private fun cleanT(s:String?)=s?.replace(Regex("\\s+")," ")?.trim()?:""
private fun isJunkLine(s:String):Boolean = s.length<40 && JUNK.containsMatchIn(s)

suspend fun fetchChapter(url:String):Chapter=withContext(Dispatchers.IO){
 val doc=JSDoc(url)
 if(url.contains("qidian.com")) return@withContext parseQidian(doc,url)
 parseGeneric(doc,url)
}
private fun JSDoc(url:String):Document=Jsoup.connect(url).userAgent(UA).timeout(20000).get()
private fun parseQidian(doc:Document,url:String):Chapter{
 val container=doc.selectFirst(".read-content")?:doc.selectFirst(".main-text-wrap")?:doc.selectFirst("#j_readContent")?:doc.selectFirst("article")?:doc.body()
 val removeSel=".author-say,.app-download,.fan-rank,.read-btn-box,.guide-box,.chapter-control,.book-cover-wrap,script,style,nav,header,footer,aside,form,button"
 val clone=container.clone(); clone.select(removeSel).remove()
 val paras=clone.select("p").map{cleanT(it.text())}.filter{it.isNotEmpty()&&!isJunkLine(it)}
 val title=cleanT(doc.selectFirst("h1")?.text()?:doc.selectFirst(".j_chapterName")?.text()?:doc.selectFirst(".content-wrap h1")?.text())
 val bt=doc.selectFirst("a[href*=book]")?.text()?:doc.selectFirst(".book-info a")?.text()?:cleanT(doc.title()).substringBefore("_").trim()
 var next=""; var prev=""
 for(a in doc.select("a")){ val t=a.text(); val h=a.absUrl("href")
  if(h.isNotEmpty()){ if(t.contains("下一章")||a.id()=="j_chapterNext")next=h
   if(t.contains("上一章")||a.id()=="j_chapterPrev")prev=h } }
 val text=paras.joinToString("\n\n")
 val bodyText=doc.body()?.text()?:""
 val paywall=bodyText.contains("VIP章节")||bodyText.contains("需要订阅")||bodyText.contains("订阅本章")||bodyText.contains("订阅后才能阅读")
 val finalText=if(paywall&&paras.size<3)text+"\n\n[订阅后可读全文]" else text
 return Chapter(bt,title,if(finalText.isEmpty())"（无正文）" else finalText,next,prev,paywall)
}
private fun parseGeneric(doc:Document,url:String):Chapter{
 val clone=doc.clone()
 clone.select("nav,header,footer,aside,form,script,style,button,select,iframe").remove()
 for(el in clone.select("*")){ val attr=(el.className()+" "+el.id()).lowercase()
  if(NAVRX.containsMatchIn(attr)) el.remove() }
 val cands=mutableListOf<Pair<Element,Int>>()
 fun score(e:Element):Int{ var sc=0
  for(line in e.text().split('\n','。','！','？')){ if(CJK.findAll(line).count()>=20)sc+=1 }
  sc-=e.select("a").text().length/2; return sc }
 cands.add(clone.body() to score(clone.body()))
 for(sel in listOf("article","main","div[class*=content]","div[id*=content]","div[class*=chapter]","div[id*=chapter]","div[class*=article]","div[class*=text]","div[class*=read]","section[class*=content]")){
  for(e in clone.select(sel))cands.add(e to score(e))
 }
 val best=cands.maxByOrNull{it.second}?.first?:clone.body()
 val leafLines=best.select("p,div").map{cleanT(it.text())}.filter{it.isNotEmpty()}
 val childLines=best.children().map{cleanT(it.text())}.filter{it.isNotEmpty()}
 val paras=(if(leafLines.isNotEmpty()) leafLines else childLines)
  .filter{it.length>=8&&!isJunkLine(it)}.distinct()
 val title=cleanT(doc.selectFirst("h1")?.text()?:doc.title())
 val bt=cleanT(doc.title()).substringBefore("_").trim()
 var next=""; var prev=""
 for(a in doc.select("a")){ val t=a.text(); val h=a.absUrl("href")
  if(h.isNotEmpty()){ if(t.contains("下一章")||t.equals("Next",true))next=h
   if(t.contains("上一章")||t.equals("Previous",true))prev=h } }
 val text=paras.joinToString("\n\n")
 return Chapter(bt,title,if(text.isEmpty())"（无正文）" else text,next,prev,text.contains("VIP章节")||text.contains("订阅本章"))
}
suspend fun fetchUrl(url:String): Pair<String, String> = withContext(Dispatchers.IO){
 try{
  val ch=fetchChapter(url)
  val body=buildString{ append("${ch.chapterTitle}\n\n"); append(ch.text) }
  ch.bookTitle to body
 }catch(e:Exception){ "" to "" }
}
suspend fun readImport(ctx:Context,uri:Uri): Pair<String, String> = withContext(Dispatchers.IO){
 try{
  val name=uri.lastPathSegment?:""
  val input=ctx.contentResolver.openInputStream(uri)?:return@withContext ("" to "")
  if(name.endsWith(".txt",true)||name.endsWith(".md",true)){
   val text=input.bufferedReader().readText(); input.close()
   val first=text.lineSequence().firstOrNull()?.trim()?:""
   val title=if(first.length in 1..60)first else "导入书籍"
   val body=if(first.length in 1..60)text.substringAfter('\n').trim() else text
   return@withContext (title to body)
  }
  if(name.endsWith(".epub",true)){
   val zip=ZipInputStream(input); val entries=mutableListOf<Pair<String,ByteArray>>()
   var e=zip.nextEntry
   while(e!=null){ val bn=e.name; if(bn.endsWith(".html")||bn.endsWith(".xhtml")||bn.endsWith(".htm")){
    val bytes=zip.readBytes(); entries.add(bn to bytes) }
    e=zip.nextEntry }
   zip.close()
   val sb=StringBuilder()
   for((_,b) in entries){ val d=Jsoup.parse(String(b),"UTF-8"); sb.append(cleanT(d.body()?.text()?:"")).append("\n\n") }
   return@withContext ("导入书籍" to sb.toString().trim())
  }
  input.close(); "" to ""
 }catch(e:Exception){ "" to "" }
}
```