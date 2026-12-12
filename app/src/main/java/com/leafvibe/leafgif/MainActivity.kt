package com.leafvibe.leafgif
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
private val Green=Color(0xFF28734A);private val Brown=Color(0xFF9A704B)
private data class GifFile(val name:String,val uri:String)
class MainActivity:ComponentActivity(){override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{GifScreen()}}}
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun GifScreen(){
 val ctx=LocalContext.current;val prefs=remember{ctx.getSharedPreferences("leafgif",0)}
 fun load():List<GifFile> = try{val a=JSONArray(prefs.getString("gifs","[]"));(0 until a.length()).map{val o=a.getJSONObject(it);GifFile(o.optString("name"),o.optString("uri"))}}catch(_:Exception){emptyList()}
 var gifs by remember{mutableStateOf(load())};var status by remember{mutableStateOf("Importe tes GIF depuis ton appareil.")}
 fun save(list:List<GifFile>){gifs=list;val a=JSONArray();list.forEach{a.put(JSONObject().put("name",it.name).put("uri",it.uri))};prefs.edit().putString("gifs",a.toString()).apply()}
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->if(uri!=null){
  try{ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}catch(_:Exception){}
  val name=uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank{"GIF"}?:"GIF"
  if(gifs.none{it.uri==uri.toString()})save(listOf(GifFile(name,uri.toString()))+gifs)
  status="GIF ajouté à ta bibliothèque."
 }}
 MaterialTheme(colorScheme=lightColorScheme(primary=Green,secondary=Brown)){Scaffold(topBar={CenterAlignedTopAppBar(title={Text("LeafGIF")})}){pad->
 Column(Modifier.fillMaxSize().padding(pad).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
 Text("Ta bibliothèque de GIF",style=MaterialTheme.typography.headlineSmall)
 Text("Importe tes animations, ouvre-les avec ton lecteur compatible et partage-les. Les fichiers restent à leur emplacement.")
 Button(onClick={picker.launch(arrayOf("image/gif"))},modifier=Modifier.fillMaxWidth()){Text("Importer un GIF")}
 Text("Ma collection • ${gifs.size}",style=MaterialTheme.typography.titleMedium)
 LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){items(gifs,key={it.uri}){gif->
 ElevatedCard(Modifier.fillMaxWidth()){Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween){
 Column(Modifier.weight(1f)){Text(gif.name,style=MaterialTheme.typography.titleMedium);Text("Animation GIF",style=MaterialTheme.typography.bodySmall)}
 TextButton(onClick={try{ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(gif.uri),"image/gif").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}catch(_:Exception){status="Aucune application compatible trouvée."}}){Text("Ouvrir")}
 TextButton(onClick={ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/gif").putExtra(Intent.EXTRA_STREAM,Uri.parse(gif.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Partager le GIF"))}){Text("Partager")}
 TextButton(onClick={save(gifs.filterNot{it.uri==gif.uri})}){Text("Retirer")}
 }}
 }}
 Text(status,style=MaterialTheme.typography.bodySmall)
 }
}}}
