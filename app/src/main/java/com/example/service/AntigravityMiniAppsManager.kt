package com.example.service

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

data class MiniAppManifest(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val accentHex: String,
    val entryRelativePath: String,
    val createdAtMs: Long
)

/**
 * Manages standalone HTML/CSS/JS Mini-Apps inside `filesDir/linux_root/workspace/mini_apps/`
 * with isolated per-app persistent key-value storage (completely separated from Private Space).
 */
object AntigravityMiniAppsManager {

    private const val MINI_APPS_SUBDIR = "mini_apps"
    private const val STORAGE_PREFS_PREFIX = "archer_mini_app_kv_"
    private const val MAX_STORAGE_VALUE_CHARS = 32_768

    fun ensureSeededAndList(context: Context): List<MiniAppManifest> {
        val root = miniAppsRoot(context)
        val existingDirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        if (existingDirs.isEmpty()) {
            seedBuiltInMiniApps(context)
        }
        return listMiniApps(context)
    }

    fun listMiniApps(context: Context): List<MiniAppManifest> {
        val root = miniAppsRoot(context)
        val dirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        return dirs.mapNotNull { dir ->
            val manifestFile = File(dir, "manifest.json")
            val indexFile = File(dir, "index.html")
            if (!manifestFile.isFile || !indexFile.isFile) return@mapNotNull null
            runCatching {
                val j = JSONObject(manifestFile.readText(StandardCharsets.UTF_8))
                val id = sanitizeId(j.optString("id", dir.name))
                MiniAppManifest(
                    id = id,
                    name = j.optString("name", id).ifBlank { id },
                    description = j.optString("description", "Local Mini-App"),
                    icon = j.optString("icon", "⚡"),
                    accentHex = j.optString("accentHex", "#00FF88"),
                    entryRelativePath = "$MINI_APPS_SUBDIR/${dir.name}/index.html",
                    createdAtMs = j.optLong("createdAtMs", dir.lastModified())
                )
            }.getOrNull()
        }.sortedByDescending { it.createdAtMs }
    }

    /**
     * Installs/pins an existing workspace HTML file as a Mini-App card.
     */
    fun installFromWorkspaceHtml(
        context: Context,
        name: String,
        description: String,
        icon: String,
        sourceRelativePath: String
    ): MiniAppManifest? {
        val (ok, html) = AntigravityRuntimeManager.readWorkspaceFile(context, sourceRelativePath)
        if (!ok || html.isBlank()) return null
        val id = sanitizeId(name.ifBlank { sourceRelativePath.substringBeforeLast('.') })
        return saveMiniApp(
            context = context,
            id = id,
            name = name.trim().ifBlank { id },
            description = description.trim().ifBlank { "Installed from $sourceRelativePath" },
            icon = icon.ifBlank { "🚀" },
            accentHex = "#00E5FF",
            htmlContent = html
        )
    }

    fun saveMiniApp(
        context: Context,
        id: String,
        name: String,
        description: String,
        icon: String,
        accentHex: String,
        htmlContent: String
    ): MiniAppManifest? {
        val safeId = sanitizeId(id)
        if (safeId.isBlank()) return null
        val relDir = "$MINI_APPS_SUBDIR/$safeId"
        val manifest = JSONObject()
            .put("id", safeId)
            .put("name", name)
            .put("description", description)
            .put("icon", icon)
            .put("accentHex", accentHex)
            .put("createdAtMs", System.currentTimeMillis())

        val wroteHtml = AntigravityRuntimeManager.writeWorkspaceFile(context, "$relDir/index.html", htmlContent)
        val wroteManifest = AntigravityRuntimeManager.writeWorkspaceFile(context, "$relDir/manifest.json", manifest.toString(2))
        if (wroteHtml == null || wroteManifest == null) return null

        return MiniAppManifest(
            id = safeId,
            name = name,
            description = description,
            icon = icon,
            accentHex = accentHex,
            entryRelativePath = "$relDir/index.html",
            createdAtMs = System.currentTimeMillis()
        )
    }

    fun deleteMiniApp(context: Context, id: String): Boolean {
        val safeId = sanitizeId(id)
        if (safeId.isBlank()) return false
        val target = AntigravityRuntimeManager.resolveSafeWorkspaceFile(
            context,
            "$MINI_APPS_SUBDIR/$safeId",
            allowRootDir = false
        ) ?: return false
        context.getSharedPreferences(STORAGE_PREFS_PREFIX + safeId, Context.MODE_PRIVATE).edit().clear().apply()
        return target.deleteRecursively()
    }

    // Scoped per-mini-app key-value storage (never shared across apps or with Private Space)
    fun kvGet(context: Context, appId: String, key: String): String {
        val safeId = sanitizeId(appId)
        val safeKey = key.trim().take(128)
        if (safeId.isBlank() || safeKey.isBlank()) return ""
        return context.getSharedPreferences(STORAGE_PREFS_PREFIX + safeId, Context.MODE_PRIVATE)
            .getString(safeKey, "")
            .orEmpty()
    }

    fun kvSet(context: Context, appId: String, key: String, value: String): Boolean {
        val safeId = sanitizeId(appId)
        val safeKey = key.trim().take(128)
        if (safeId.isBlank() || safeKey.isBlank() || value.length > MAX_STORAGE_VALUE_CHARS) return false
        context.getSharedPreferences(STORAGE_PREFS_PREFIX + safeId, Context.MODE_PRIVATE)
            .edit()
            .putString(safeKey, value)
            .apply()
        return true
    }

    private fun miniAppsRoot(context: Context): File {
        val workspace = AntigravityRuntimeManager.workspaceDir(context).apply { if (!exists()) mkdirs() }
        return File(workspace, MINI_APPS_SUBDIR).apply { if (!exists()) mkdirs() }
    }

    private fun sanitizeId(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "app_${System.currentTimeMillis() % 10000}" }
    }

    private fun seedBuiltInMiniApps(context: Context) {
        saveMiniApp(
            context = context,
            id = "json_base64_lab",
            name = "JSON & Base64 Lab",
            description = "Format, validate JSON & encode/decode Base64 offline",
            icon = "{ }",
            accentHex = "#00FF88",
            htmlContent = MINI_APP_JSON_LAB_HTML
        )
        saveMiniApp(
            context = context,
            id = "dev_sci_calc",
            name = "Dev & Sci Calculator",
            description = "Scientific expressions + live HEX / BIN / DEC converter",
            icon = "∑",
            accentHex = "#00E5FF",
            htmlContent = MINI_APP_DEV_CALC_HTML
        )
        saveMiniApp(
            context = context,
            id = "focus_pomodoro",
            name = "Focus Timer & Tasks",
            description = "Pomodoro sprint timer with persistent task storage",
            icon = "⏱",
            accentHex = "#FFB300",
            htmlContent = MINI_APP_FOCUS_BOARD_HTML
        )
    }

    private val MINI_APP_JSON_LAB_HTML = """
<!DOCTYPE html>
<html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>JSON & Base64 Lab</title>
<style>
body{margin:0;padding:14px;background:#050A08;color:#D6F5E3;font-family:monospace}
h3{margin:0 0 10px;color:#00FF88}
textarea{width:100%;height:160px;box-sizing:border-box;background:#0B1611;color:#E6FFF2;border:1px solid #1E4D34;border-radius:10px;padding:10px;font-family:monospace;font-size:13px}
.row{display:flex;flex-wrap:wrap;gap:8px;margin:10px 0}
button{flex:1;min-width:96px;padding:10px;border:none;border-radius:8px;background:#00FF88;color:#041009;font-weight:bold;cursor:pointer}
button.alt{background:#00E5FF}
#msg{font-size:12px;color:#7FA392;margin-top:8px;white-space:pre-wrap}
</style></head><body>
<h3>{ } JSON &amp; Base64 Lab</h3>
<textarea id="inp" placeholder='{"hello":"archer","status":"live"}'></textarea>
<div class="row">
  <button onclick="fmt(2)">Format JSON</button>
  <button onclick="fmt(0)">Minify</button>
  <button class="alt" onclick="b64(true)">Base64 Enc</button>
  <button class="alt" onclick="b64(false)">Base64 Dec</button>
</div>
<div id="msg">Ready.</div>
<script>
const inp=document.getElementById('inp'), msg=document.getElementById('msg');
function fmt(sp){try{const o=JSON.parse(inp.value);inp.value=JSON.stringify(o,null,sp);msg.style.color='#00FF88';msg.textContent='Valid JSON ('+inp.value.length+' chars)';}catch(e){msg.style.color='#FF5C8A';msg.textContent='JSON Error: '+e.message;}}
function b64(enc){try{inp.value=enc?btoa(unescape(encodeURIComponent(inp.value))):decodeURIComponent(escape(atob(inp.value.trim())));msg.style.color='#00E5FF';msg.textContent=enc?'Encoded to Base64':'Decoded from Base64';}catch(e){msg.style.color='#FF5C8A';msg.textContent='Base64 Error: '+e.message;}}
</script></body></html>
    """.trimIndent()

    private val MINI_APP_DEV_CALC_HTML = """
<!DOCTYPE html>
<html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Dev Calculator</title>
<style>
body{margin:0;padding:14px;background:#050A08;color:#D6F5E3;font-family:monospace}
input{width:100%;box-sizing:border-box;padding:14px;background:#0B1611;color:#00FF88;border:1px solid #1E4D34;border-radius:10px;font-size:20px;font-family:monospace;text-align:right}
.bases{display:grid;gap:6px;margin:10px 0;padding:10px;background:#09130E;border-radius:10px;border:1px solid #143122;font-size:12px}
.grid{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}
button{padding:14px 6px;border-radius:10px;border:1px solid #1C3E2C;background:#0E1E16;color:#E6FFF2;font-size:16px;font-weight:bold;cursor:pointer}
button.op{background:#123326;color:#00E5FF}
button.eq{background:#00FF88;color:#041009}
</style></head><body>
<input id="expr" value="0" readonly>
<div class="bases">
  <div>HEX: <span id="hx">0</span></div>
  <div>BIN: <span id="bn">0</span></div>
  <div>OCT: <span id="oc">0</span></div>
</div>
<div class="grid" id="keys"></div>
<script>
const e=document.getElementById('expr'), hx=document.getElementById('hx'), bn=document.getElementById('bn'), oc=document.getElementById('oc');
const ks=['C','(',')','/','7','8','9','*','4','5','6','-','1','2','3','+','0','.','%','='];
function upd(v){const n=Math.trunc(Number(v));if(Number.isFinite(n)){hx.textContent='0x'+n.toString(16).toUpperCase();bn.textContent='0b'+n.toString(2);oc.textContent='0o'+n.toString(8);}}
ks.forEach(k=>{const b=document.createElement('button');b.textContent=k;if('/*-+%()C'.includes(k))b.className='op';if(k==='=')b.className='eq';b.onclick=()=>{if(k==='C'){e.value='0';upd(0);return;}if(k==='='){try{const r=Function('"use strict";return ('+e.value+')')();e.value=String(r);upd(r);}catch(_){e.value='ERR';}return;}e.value=(e.value==='0'||e.value==='ERR')?k:(e.value+k);};document.getElementById('keys').appendChild(b);});
</script></body></html>
    """.trimIndent()

    private val MINI_APP_FOCUS_BOARD_HTML = """
<!DOCTYPE html>
<html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Focus Board</title>
<style>
body{margin:0;padding:14px;background:#050A08;color:#D6F5E3;font-family:monospace}
.timer{text-align:center;padding:16px;background:#0B1611;border:1px solid #00FF88;border-radius:12px;margin-bottom:12px}
#clk{font-size:40px;color:#00FF88;font-weight:bold;margin:6px 0}
.row{display:flex;gap:8px;justify-content:center}
button{padding:10px 14px;border:none;border-radius:8px;background:#00FF88;color:#041009;font-weight:bold;cursor:pointer}
button.sec{background:#183326;color:#D6F5E3}
input{flex:1;padding:10px;background:#0B1611;color:#fff;border:1px solid #1D3E2D;border-radius:8px;font-family:monospace}
ul{list-style:none;padding:0;margin:10px 0 0;display:grid;gap:6px}
li{display:flex;justify-content:space-between;align-items:center;padding:10px;background:#0B1611;border:1px solid #143122;border-radius:8px}
li.done span{text-decoration:line-through;color:#7FA392}
</style></head><body>
<div class="timer">
  <div>FOCUS POMODORO</div>
  <div id="clk">25:00</div>
  <div class="row"><button onclick="toggle()">Start / Pause</button><button class="sec" onclick="reset()">Reset</button></div>
</div>
<div class="row"><input id="t" placeholder="Add sprint task..."><button onclick="add()">Add</button></div>
<ul id="list"></ul>
<script>
let sec=1500, iv=null, tasks=[];
function load(){try{const raw=(window.ArcherMiniApp&&window.ArcherMiniApp.getItem('tasks'))||localStorage.getItem('archer_tasks')||'[]';tasks=JSON.parse(raw);}catch(_){tasks=[];}render();}
function save(){const raw=JSON.stringify(tasks);try{if(window.ArcherMiniApp)window.ArcherMiniApp.setItem('tasks',raw);localStorage.setItem('archer_tasks',raw);}catch(_){}}
function draw(){const m=String(Math.floor(sec/60)).padStart(2,'0'), s=String(sec%60).padStart(2,'0');document.getElementById('clk').textContent=m+':'+s;}
function toggle(){if(iv){clearInterval(iv);iv=null;return;}iv=setInterval(()=>{if(sec>0){sec--;draw();}else{clearInterval(iv);iv=null;}},1000);}
function reset(){clearInterval(iv);iv=null;sec=1500;draw();}
function add(){const inp=document.getElementById('t');if(!inp.value.trim())return;tasks.unshift({text:inp.value.trim(),done:false});inp.value='';save();render();}
function render(){const ul=document.getElementById('list');ul.innerHTML='';tasks.forEach((it,i)=>{const li=document.createElement('li');if(it.done)li.className='done';const sp=document.createElement('span');sp.textContent=it.text;sp.onclick=()=>{tasks[i].done=!tasks[i].done;save();render();};const del=document.createElement('button');del.className='sec';del.textContent='×';del.onclick=()=>{tasks.splice(i,1);save();render();};li.append(sp,del);ul.appendChild(li);});}
load();draw();
</script></body></html>
    """.trimIndent()
}
