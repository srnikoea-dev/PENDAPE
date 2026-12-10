package id.pendape.cbt

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

val Navy = Color(0xFF2E4A67)
val Slate = Color(0xFF5B7590)
val Soft = Color(0xFFEAF0F6)
val Bg = Color(0xFFF4F7FB)
val Ink = Color(0xFF1F2A37)

@OptIn(ExperimentalTextApi::class)
val Jakarta = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(800)))
)

data class Exam(val mapel: String, val kelas: String, val durasi: Int, val token: String, val opsi: Int, val kunci: List<String>, val pdf: ByteArray)
data class Hasil(val nama: String, val kelas: String, val mapel: String, val skor: Int, val benar: Int, val salah: Int, val waktu: String)

class MainActivity : ComponentActivity() {
    var incoming by mutableStateOf<Uri?>(null)
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (s == null) handle(intent)
        setContent { Theme { App(this) } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handle(intent) }
    private fun handle(i: Intent?) { if (i?.action == Intent.ACTION_VIEW && i.data != null) incoming = i.data }
    fun lock() { try { startLockTask() } catch (_: Exception) {} }
    fun unlock() { try { stopLockTask() } catch (_: Exception) {} }
}

@Composable
fun Theme(content: @Composable () -> Unit) {
    val d = Typography()
    fun s(t: androidx.compose.ui.text.TextStyle, size: Int) = t.copy(fontFamily = Jakarta, fontSize = size.sp, lineHeight = (size + 7).sp)
    MaterialTheme(
        colorScheme = lightColorScheme(primary = Navy, onPrimary = Color.White, secondary = Slate, background = Bg, surface = Bg, onSurface = Ink, onBackground = Ink),
        typography = d.copy(
            bodyLarge = s(d.bodyLarge, 16), bodyMedium = s(d.bodyMedium, 15), titleLarge = s(d.titleLarge, 20),
            headlineMedium = s(d.headlineMedium, 24), labelLarge = s(d.labelLarge, 15), bodySmall = s(d.bodySmall, 13)
        ), content = content
    )
}

// ---------- Data & penyimpanan ----------
fun parseExam(ctx: Context, uri: Uri): Pair<Exam?, String> = try {
    val t = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }.trim().removePrefix("\uFEFF")
    val o = JSONObject(t)
    val kunci = o.getString("kunci").uppercase().filter { it in "ABCDE" }.map { it.toString() }
    if (kunci.isEmpty()) error("Kunci kosong")
    Pair(Exam(o.getString("mapel"), o.optString("kelas", ""), o.get("durasi").toString().toDouble().toInt(), o.get("token").toString(),
        o.optInt("opsi", 4), kunci, Base64.decode(o.getString("pdf"), Base64.DEFAULT)), "")
} catch (e: Throwable) { Pair(null, e.message ?: "format salah") }

fun parseKunci(s: String): List<String> = s.uppercase().filter { it in "ABCDE" }.map { it.toString() }

fun examId(e: Exam) = "${e.mapel.trim().lowercase()}|${e.kelas.trim().lowercase()}|${e.token}"
fun sudahIkut(ctx: Context, e: Exam) = ctx.getSharedPreferences("akses", 0).getStringSet("id", emptySet())!!.contains(examId(e))
fun tandaiIkut(ctx: Context, e: Exam) {
    val p = ctx.getSharedPreferences("akses", 0)
    p.edit().putStringSet("id", p.getStringSet("id", emptySet())!!.toMutableSet().apply { add(examId(e)) }).apply()
}
fun getPin(ctx: Context) = ctx.getSharedPreferences("pengaturan", 0).getString("pin", "123456")!!
fun setPin(ctx: Context, p: String) = ctx.getSharedPreferences("pengaturan", 0).edit().putString("pin", p).apply()

fun saveHasil(ctx: Context, h: Hasil) {
    val p = ctx.getSharedPreferences("riwayat", 0)
    val a = JSONArray(p.getString("d", "[]"))
    a.put(JSONObject().put("nama", h.nama).put("kelas", h.kelas).put("mapel", h.mapel).put("skor", h.skor)
        .put("benar", h.benar).put("salah", h.salah).put("waktu", h.waktu))
    p.edit().putString("d", a.toString()).apply()
}

fun loadHasil(ctx: Context): List<Hasil> {
    val a = JSONArray(ctx.getSharedPreferences("riwayat", 0).getString("d", "[]"))
    return (a.length() - 1 downTo 0).map {
        val o = a.getJSONObject(it)
        Hasil(o.getString("nama"), o.getString("kelas"), o.getString("mapel"), o.getInt("skor"), o.getInt("benar"), o.getInt("salah"), o.getString("waktu"))
    }
}

fun cut(s: String, n: Int) = if (s.length > n) s.take(n - 1) + "…" else s

fun exportPdf(ctx: Context, uri: Uri, list: List<Hasil>) {
    val doc = PdfDocument()
    val p = Paint().apply { textSize = 9f; color = AColor.rgb(31, 42, 55) }
    val b = Paint(p).apply { isFakeBoldText = true }
    val xs = floatArrayOf(30f, 52f, 180f, 235f, 345f, 385f, 425f, 465f)
    fun row(c: Canvas, y: Float, v: List<String>, pt: Paint) { v.forEachIndexed { i, s -> c.drawText(s, xs[i], y, pt) } }
    val tgl = SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id")).format(Date())
    var no = 0; var idx = 0
    do {
        no++
        val pg = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, no).create())
        val c = pg.canvas
        c.drawText("REKAP NILAI UJIAN - PENDAPE", 30f, 45f, Paint(b).apply { textSize = 15f })
        c.drawText("Diekspor: $tgl   |   Halaman $no", 30f, 62f, p)
        row(c, 90f, listOf("No", "Nama", "Kelas", "Mapel", "Skor", "Benar", "Salah", "Waktu"), b)
        c.drawLine(30f, 96f, 565f, 96f, p)
        var y = 113f
        while (idx < list.size && y < 800f) {
            val h = list[idx]
            row(c, y, listOf("${idx + 1}", cut(h.nama, 25), cut(h.kelas, 9), cut(h.mapel, 21), "${h.skor}", "${h.benar}", "${h.salah}", h.waktu), p)
            y += 17f; idx++
        }
        doc.finishPage(pg)
    } while (idx < list.size)
    ctx.contentResolver.openOutputStream(uri)?.use { doc.writeTo(it) }
    doc.close()
}

// ---------- Navigasi ----------
@Composable
fun App(act: MainActivity) {
    var screen by remember { mutableStateOf("splash") }
    var exam by remember { mutableStateOf<Exam?>(null) }
    var nama by remember { mutableStateOf("") }
    var kelas by remember { mutableStateOf("") }
    var hasil by remember { mutableStateOf<Hasil?>(null) }
    var blocked by remember { mutableStateOf(false) }
    fun bukaUjian(u: Uri) {
        val (e, err) = parseExam(act, u)
        if (e == null) Toast.makeText(act, "File ujian tidak valid: $err", Toast.LENGTH_LONG).show()
        else if (sudahIkut(act, e)) blocked = true
        else { exam = e; screen = "info" }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) bukaUjian(u) }
    val inc = act.incoming
    LaunchedEffect(inc, screen) {
        if (inc != null && screen != "splash") { act.incoming = null; if (screen != "ujian") bukaUjian(inc) }
    }
    when (screen) {
        "splash" -> Splash { screen = "home" }
        "home" -> Home(onPilih = { picker.launch(arrayOf("*/*")) }, onRiwayat = { screen = "riwayat" }, onDonasi = { screen = "donasi" }, onGuru = { screen = "pin" })
        "donasi" -> Donasi { screen = "home" }
        "info" -> Info(exam!!, onBack = { screen = "home" }) { n, k -> nama = n; kelas = k; tandaiIkut(act, exam!!); act.lock(); screen = "ujian" }
        "ujian" -> ExamScreen(exam!!, nama, kelas) { jawab ->
            val e = exam!!
            val b = e.kunci.indices.count { jawab.getOrNull(it) == e.kunci[it] }
            val h = Hasil(nama, kelas, e.mapel, b * 100 / e.kunci.size, b, e.kunci.size - b,
                SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id")).format(Date()))
            saveHasil(act, h); hasil = h; act.unlock(); screen = "hasil"
        }
        "hasil" -> HasilScreen(hasil!!) { screen = "home" }
        "riwayat" -> Riwayat { screen = "home" }
        "pin" -> Pin(onBack = { screen = "home" }) { screen = "guru" }
        "guru" -> Guru { screen = "home" }
    }
    if (blocked) AlertDialog(onDismissRequest = { blocked = false },
        title = { Text("Akses Ditolak", fontWeight = FontWeight.Bold) },
        text = { Text("Maaf, anda tidak bisa mengakses ujian ini. Anda telah mengikuti ujian ini") },
        confirmButton = { TextButton({ blocked = false }) { Text("Mengerti", fontWeight = FontWeight.Bold) } })
}

// ---------- Komponen umum ----------
@Composable
fun Splash(next: () -> Unit) {
    LaunchedEffect(Unit) { delay(2500); next() }
    Column(Modifier.fillMaxSize().background(Bg).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.logo), null, Modifier.size(170.dp))
        Spacer(Modifier.height(16.dp))
        Text("PENDAPE", fontFamily = Jakarta, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Navy)
        Text("Penilaian Digital Peserta Didik", fontFamily = Jakarta, fontSize = 16.sp, color = Slate, textAlign = TextAlign.Center)
        Spacer(Modifier.weight(1f))
        Text("Dikembangkan oleh Niko EA, M.Pd.", fontFamily = Jakarta, fontSize = 13.sp, color = Slate)
    }
}

@Composable
fun BigBtn(t: String, modifier: Modifier = Modifier.fillMaxWidth(), outline: Boolean = false, onClick: () -> Unit) {
    val m = modifier.height(50.dp)
    if (outline) OutlinedButton(onClick, m, shape = RoundedCornerShape(14.dp)) { Text(t, fontWeight = FontWeight.SemiBold) }
    else Button(onClick, m, shape = RoundedCornerShape(14.dp)) { Text(t, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun Page(title: String, onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Navy).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) Text("←  ", color = Color.White, fontSize = 22.sp, modifier = Modifier.clickable { onBack() })
            Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun Home(onPilih: () -> Unit, onRiwayat: () -> Unit, onDonasi: () -> Unit, onGuru: () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Soft).padding(22.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(96.dp))
                Spacer(Modifier.height(8.dp))
                Text("Selamat Datang di", style = MaterialTheme.typography.bodyLarge)
                Text("PENDAPE", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Navy, fontFamily = Jakarta)
                Spacer(Modifier.height(6.dp))
                Text("Tetap semangat mengikuti ujian hari ini dan utamakan kejujuran.", textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Spacer(Modifier.height(28.dp))
        BigBtn("Pilih Ujian", onClick = onPilih)
        Spacer(Modifier.height(10.dp))
        BigBtn("Riwayat Ujian", outline = true, onClick = onRiwayat)
        Spacer(Modifier.height(10.dp))
        BigBtn("Donasi", outline = true, onClick = onDonasi)
        Spacer(Modifier.weight(1f))
        Text("Menu Guru", color = Slate, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onGuru() }.padding(12.dp))
    }
}

@Composable
fun Info(e: Exam, onBack: () -> Unit, onStart: (String, String) -> Unit) {
    var token by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(false) }
    var nama by remember { mutableStateOf("") }
    var kelas by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    Page("Informasi Ujian", onBack) {
        Card(colors = CardDefaults.cardColors(containerColor = Soft), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Ujian anda hari ini adalah :", fontWeight = FontWeight.Bold)
                Text("Mapel : ${e.mapel}"); Text("Kelas : ${e.kelas}"); Text("Durasi : ${e.durasi} menit")
            }
        }
        if (!ok) {
            OutlinedTextField(token, { token = it }, label = { Text("Masukkan Token") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            BigBtn("Verifikasi Token") {
                if (token.trim().equals(e.token, true)) ok = true else Toast.makeText(ctx, "Token salah", Toast.LENGTH_SHORT).show()
            }
        } else {
            OutlinedTextField(nama, { nama = it }, label = { Text("Nama Siswa") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(kelas, { kelas = it }, label = { Text("Kelas") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Perhatian: ujian hanya dapat diikuti satu kali pada perangkat ini.", style = MaterialTheme.typography.bodySmall, color = Slate)
            BigBtn("Mulai Ujian") {
                if (nama.isBlank() || kelas.isBlank()) Toast.makeText(ctx, "Lengkapi nama & kelas", Toast.LENGTH_SHORT).show()
                else onStart(nama.trim(), kelas.trim())
            }
        }
    }
}

// ---------- Ujian ----------
@Composable
fun PdfView(bytes: ByteArray, modifier: Modifier) {
    val ctx = LocalContext.current
    val pages by produceState<List<Bitmap>>(emptyList(), bytes) {
        value = kotlinx.coroutines.withContext(Dispatchers.Default) {
            val f = File(ctx.cacheDir, "soal.pdf").apply { writeBytes(bytes) }
            val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
            val l = (0 until r.pageCount).map { i ->
                val p = r.openPage(i); val w = 1200; val h = w * p.height / p.width
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(AColor.WHITE) }
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); p.close(); b
            }
            r.close(); l
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    val sw = LocalConfiguration.current.screenWidthDp
    Box(modifier.background(Color(0xFFE3E8EE))) {
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    if (ev.changes.size > 1) { scale = (scale * ev.calculateZoom()).coerceIn(0.6f, 4f); ev.changes.forEach { it.consume() } }
                } while (ev.changes.any { it.pressed })
            }
        }) {
            LazyColumn(Modifier.width((sw * scale).dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(pages) { _, b -> Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
            }
        }
    }
}

@Composable
fun NavBtn(t: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.width(46.dp).height(38.dp), enabled = enabled,
        shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(0.dp)) {
        Text(t, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ExamScreen(e: Exam, nama: String, kelas: String, onDone: (List<String>) -> Unit) {
    val n = e.kunci.size
    val ans = remember { mutableStateListOf<String>().apply { repeat(n) { add("") } } }
    var cur by remember { mutableIntStateOf(0) }
    var left by remember { mutableIntStateOf(e.durasi * 60) }
    var confirm by remember { mutableStateOf(false) }
    var showNav by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (left > 0) { delay(1000); left-- }; onDone(ans.toList()) }
    BackHandler {}
    val letters = "ABCDE".take(e.opsi.coerceIn(2, 5))
    val pilih = if (ans[cur].isEmpty()) "-" else ans[cur]
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Navy).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.mapel, color = Color.White, fontWeight = FontWeight.Bold)
                Text("$nama • $kelas", color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            Text("%02d:%02d".format(left / 60, left % 60), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        PdfView(e.pdf, Modifier.weight(1f).fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            NavBtn("‹", cur > 0) { cur = (cur - 1).coerceAtLeast(0) }
            Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(Soft).clickable { showNav = true }, Alignment.Center) {
                Text("Soal ${cur + 1}/$n  •  Jawaban: $pilih  ▾", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Navy)
            }
            NavBtn("›", cur < n - 1) { cur = (cur + 1).coerceAtMost(n - 1) }
            Button({ confirm = true }, Modifier.height(38.dp), shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Selesai", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp, top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in letters) {
                val sel = ans[cur] == c.toString()
                Button({ ans[cur] = c.toString() }, Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (sel) Navy else Soft, contentColor = if (sel) Color.White else Navy),
                    contentPadding = PaddingValues(0.dp)) { Text("$c", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (showNav) Dialog(onDismissRequest = { showNav = false }, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = RoundedCornerShape(18.dp), color = Color.White) {
            Column(Modifier.padding(16.dp)) {
                Text("Navigasi Soal", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                Text("Terjawab ${ans.count { it.isNotEmpty() }} dari $n soal", style = MaterialTheme.typography.bodySmall, color = Slate)
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(GridCells.Adaptive(60.dp), Modifier.heightIn(max = 380.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(n) { i ->
                        val a = ans[i]; val done = a.isNotEmpty()
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (done) Navy else Color.White)
                            .border(if (i == cur) 3.dp else 1.dp, if (i == cur) Color(0xFF3E8E9E) else Slate.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                            .clickable { cur = i; showNav = false }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${i + 1}", fontSize = 12.sp, color = if (done) Color.White.copy(alpha = 0.8f) else Slate)
                            Text(if (done) a else "–", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (done) Color.White else Slate)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton({ showNav = false }, Modifier.align(Alignment.End)) { Text("Tutup", fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = {}, title = { Text("Kumpulkan Jawaban?", fontWeight = FontWeight.Bold) },
        text = { Text("Apakah anda yakin mengumpulkan jawaban?\nBelum dijawab: ${ans.count { it.isEmpty() }} soal") },
        confirmButton = { TextButton({ onDone(ans.toList()) }) { Text("Ya, Kumpulkan", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Periksa Kembali") } })
}

@Composable
fun HasilScreen(h: Hasil, onHome: () -> Unit) {
    BackHandler { onHome() }
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text("Ujian Selesai", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("${h.nama} • ${h.kelas}")
        Spacer(Modifier.height(20.dp))
        Box(Modifier.size(180.dp).clip(RoundedCornerShape(90.dp)).background(Navy), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SKOR", color = Color.White); Text("${h.skor}", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(20.dp))
        Text("Jawaban benar : ${h.benar}", fontWeight = FontWeight.SemiBold)
        Text("Jawaban salah : ${h.salah}", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        BigBtn("Kembali ke Beranda", onClick = onHome)
    }
}

@Composable
fun Riwayat(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(loadHasil(ctx)) }
    var exported by remember { mutableStateOf(false) }
    var konfirm by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) {
            try { exportPdf(ctx, u, list); exported = true; Toast.makeText(ctx, "Nilai berhasil diekspor", Toast.LENGTH_LONG).show() }
            catch (e: Exception) { Toast.makeText(ctx, "Gagal ekspor: ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }
    Page("Riwayat Ujian", onBack) {
        BigBtn("Ekspor Nilai (PDF)") {
            if (list.isEmpty()) Toast.makeText(ctx, "Belum ada data untuk diekspor", Toast.LENGTH_SHORT).show()
            else save.launch("Riwayat_Nilai_PENDAPE.pdf")
        }
        if (exported && list.isNotEmpty()) BigBtn("Hapus Riwayat Ujian", outline = true) { konfirm = true }
        if (list.isEmpty()) Text("Belum ada riwayat ujian.")
        list.forEach {
            Card(colors = CardDefaults.cardColors(containerColor = Soft), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp).fillMaxWidth()) {
                    Text(it.mapel, fontWeight = FontWeight.Bold); Text("${it.nama} • ${it.kelas}")
                    Text("Skor ${it.skor}  |  Benar ${it.benar}  |  Salah ${it.salah}", color = Navy, fontWeight = FontWeight.SemiBold)
                    Text(it.waktu, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (konfirm) AlertDialog(onDismissRequest = { konfirm = false },
        title = { Text("Hapus Riwayat?", fontWeight = FontWeight.Bold) },
        text = { Text("Semua riwayat ujian akan dihapus dan tidak dapat dikembalikan. Pastikan file PDF sudah tersimpan.") },
        confirmButton = { TextButton({
            ctx.getSharedPreferences("riwayat", 0).edit().clear().apply(); list = emptyList(); exported = false; konfirm = false
            Toast.makeText(ctx, "Riwayat dihapus", Toast.LENGTH_SHORT).show()
        }) { Text("Ya, Hapus", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton({ konfirm = false }) { Text("Batal") } })
}

@Composable
fun Donasi(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Page("Donasi", onBack) {
        Card(colors = CardDefaults.cardColors(containerColor = Soft), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(20.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Kamu suka dengan aplikasi ini?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text("Silahkan bantu kami agar aplikasi ini tetap gratis bebas iklan dengan donasi seikhlasnya.", textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text("GoPay", fontWeight = FontWeight.SemiBold, color = Slate)
                Text("083179702742", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
        }
        BigBtn("Salin Nomor GoPay") {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("GoPay", "083179702742"))
            Toast.makeText(ctx, "Nomor GoPay disalin", Toast.LENGTH_SHORT).show()
        }
        Text("Terima kasih atas dukungan Anda.", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Slate)
    }
}

// ---------- Guru ----------
@Composable
fun Pin(onBack: () -> Unit, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    Page("Menu Guru", onBack) {
        Text("Masukkan PIN Guru")
        OutlinedTextField(pin, { if (it.length <= 8) pin = it.filter(Char::isDigit) }, Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        BigBtn("Masuk") { if (pin == getPin(ctx)) onOk() else Toast.makeText(ctx, "PIN salah", Toast.LENGTH_SHORT).show() }
    }
}

data class Soal(val id: String, val mapel: String, val kelas: String, val durasi: Int, val token: String, val opsi: Int, val kunci: String)

fun soalDir(ctx: Context) = File(ctx.filesDir, "soal").apply { mkdirs() }

fun loadSoal(ctx: Context): List<Soal> = soalDir(ctx).listFiles { f -> f.name.endsWith(".meta") }.orEmpty()
    .sortedByDescending { it.lastModified() }.mapNotNull { f ->
        try {
            val o = JSONObject(f.readText())
            Soal(f.nameWithoutExtension, o.getString("mapel"), o.optString("kelas", ""), o.getInt("durasi"), o.getString("token"), o.optInt("opsi", 4), o.getString("kunci"))
        } catch (e: Exception) { null }
    }

fun metaJson(s: Soal) = JSONObject().put("mapel", s.mapel).put("kelas", s.kelas).put("durasi", s.durasi)
    .put("token", s.token).put("opsi", s.opsi).put("kunci", s.kunci)

fun simpanSoal(ctx: Context, s: Soal, pdfB64: String?) {
    val d = soalDir(ctx)
    val full = File(d, s.id + ".json")
    val pdf = pdfB64 ?: JSONObject(full.readText()).getString("pdf")
    full.writeText(metaJson(s).put("pdf", pdf).toString())
    File(d, s.id + ".meta").writeText(metaJson(s).toString())
}

fun hapusSoal(ctx: Context, s: Soal) {
    File(soalDir(ctx), s.id + ".json").delete(); File(soalDir(ctx), s.id + ".meta").delete()
}

fun bagikan(ctx: Context, s: Soal) {
    val dir = File(ctx.cacheDir, "ujian").apply { mkdirs() }
    val f = File(dir, "ujian_${s.mapel}_${s.kelas}.json".replace(Regex("[^A-Za-z0-9_.-]"), "_"))
    File(soalDir(ctx), s.id + ".json").copyTo(f, overwrite = true)
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fp", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Kirim ujian"))
}

@Composable
fun EditSoal(s: Soal, onSave: (Soal) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var mapel by remember { mutableStateOf(s.mapel) }
    var kelas by remember { mutableStateOf(s.kelas) }
    var durasi by remember { mutableStateOf(s.durasi.toString()) }
    var token by remember { mutableStateOf(s.token) }
    var opsi by remember { mutableIntStateOf(s.opsi) }
    var kunci by remember { mutableStateOf(s.kunci.replace(",", "")) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit Info & Kunci", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(mapel, { mapel = it }, label = { Text("Mata Pelajaran") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(kelas, { kelas = it }, label = { Text("Kelas") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(durasi, { durasi = it.filter(Char::isDigit) }, label = { Text("Durasi (menit)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(token, { token = it }, label = { Text("Token") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (o in listOf(4, 5)) Button({ opsi = o }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = if (opsi == o) Navy else Soft, contentColor = if (opsi == o) Color.White else Navy)) {
                        Text(if (o == 4) "A – D" else "A – E")
                    }
                }
                OutlinedTextField(kunci, { kunci = it.uppercase().filter { c -> c in "ABCDE, " } }, label = { Text("Kunci jawaban") }, modifier = Modifier.fillMaxWidth())
                Text("Jumlah soal: ${parseKunci(kunci).size}", style = MaterialTheme.typography.bodySmall, color = Slate)
            }
        },
        confirmButton = { TextButton({
            val k = parseKunci(kunci); val valid = "ABCDE".take(opsi)
            if (mapel.isBlank() || token.isBlank() || durasi.isBlank() || k.isEmpty()) Toast.makeText(ctx, "Lengkapi semua data", Toast.LENGTH_SHORT).show()
            else if (k.any { c -> c.any { it !in valid } }) Toast.makeText(ctx, "Kunci memuat huruf di luar opsi $valid", Toast.LENGTH_LONG).show()
            else onSave(s.copy(mapel = mapel.trim(), kelas = kelas.trim(), durasi = durasi.toInt(), token = token.trim(), opsi = opsi, kunci = k.joinToString(",")))
        }) { Text("Simpan", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onDismiss) { Text("Batal") } })
}

@Composable
fun Guru(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var pdf by remember { mutableStateOf<ByteArray?>(null) }
    var pdfName by remember { mutableStateOf("Belum ada file") }
    var mapel by remember { mutableStateOf("") }; var kelas by remember { mutableStateOf("") }
    var durasi by remember { mutableStateOf("60") }; var token by remember { mutableStateOf("") }
    var kunci by remember { mutableStateOf("") }; var opsi by remember { mutableIntStateOf(4) }
    var pinBaru by remember { mutableStateOf("") }
    var daftar by remember { mutableStateOf(loadSoal(ctx)) }
    var edit by remember { mutableStateOf<Soal?>(null) }
    var hapus by remember { mutableStateOf<Soal?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { pdf = ctx.contentResolver.openInputStream(u)?.readBytes(); pdfName = u.lastPathSegment ?: "soal.pdf" }
    }
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
    @Composable fun Step(t: String, c: @Composable ColumnScope.() -> Unit) = Card(colors = CardDefaults.cardColors(containerColor = Soft), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.padding(14.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(t, fontWeight = FontWeight.Bold, color = Navy); c() }
    }
    val parsed = parseKunci(kunci)
    Page("Buat Soal", onBack) {
        Step("1. Unggah PDF") { Text(pdfName); BigBtn("Pilih File PDF") { pick.launch(arrayOf("application/pdf")) } }
        Step("2. Input Kunci Jawaban") {
            Text("Jumlah pilihan jawaban")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (o in listOf(4, 5)) Button({ opsi = o }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (opsi == o) Navy else Color.White, contentColor = if (opsi == o) Color.White else Navy)) {
                    Text(if (o == 4) "A – D" else "A – E")
                }
            }
            OutlinedTextField(kunci, { kunci = it.uppercase().filter { c -> c in "ABCDE, " } }, label = { Text("Contoh: ABCDABCDE") }, modifier = Modifier.fillMaxWidth())
            Text("Tulis satu huruf kunci untuk tiap soal secara berurutan, mis. ABCDA (koma atau spasi boleh). Tiap soal hanya satu jawaban benar.",
                style = MaterialTheme.typography.bodySmall, color = Slate)
            Text("Jumlah soal: ${parsed.size}", fontWeight = FontWeight.SemiBold)
        }
        Step("3. Buat Soal") {
            OutlinedTextField(mapel, { mapel = it }, label = { Text("Mata Pelajaran") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(kelas, { kelas = it }, label = { Text("Kelas") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(durasi, { durasi = it.filter(Char::isDigit) }, label = { Text("Durasi (menit)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(token, { token = it }, label = { Text("Token Ujian") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            BigBtn("Buat Soal") {
                val p = pdf
                val valid = "ABCDE".take(opsi)
                if (p == null || parsed.isEmpty() || mapel.isBlank() || token.isBlank() || durasi.isBlank()) toast("Lengkapi semua data (PDF, kunci, mapel, durasi, token)")
                else if (parsed.any { k -> k.any { it !in valid } }) toast("Kunci memuat huruf di luar opsi $valid")
                else {
                    simpanSoal(ctx, Soal("s" + System.currentTimeMillis(), mapel.trim(), kelas.trim(), durasi.toInt(), token.trim(), opsi, parsed.joinToString(",")),
                        Base64.encodeToString(p, Base64.NO_WRAP))
                    daftar = loadSoal(ctx); pdf = null; pdfName = "Belum ada file"; kunci = ""; token = ""
                    toast("Soal berhasil dibuat dan masuk ke Daftar Soal")
                }
            }
        }
        Step("4. Daftar Soal (${daftar.size})") {
            if (daftar.isEmpty()) Text("Belum ada soal yang dibuat.")
            daftar.forEach { s ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${s.mapel} • ${s.kelas}", fontWeight = FontWeight.Bold)
                        Text("${s.kunci.split(",").size} soal • ${s.durasi} menit • Token: ${s.token} • ${if (s.opsi == 5) "A–E" else "A–D"}", style = MaterialTheme.typography.bodySmall, color = Slate)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton({ try { bagikan(ctx, s) } catch (e: Exception) { toast("Gagal membagikan: ${e.message}") } }, Modifier.weight(1f).height(38.dp),
                                shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(0.dp)) { Text("Kirim", fontSize = 13.sp) }
                            OutlinedButton({ edit = s }, Modifier.weight(1f).height(38.dp),
                                shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(0.dp)) { Text("Edit", fontSize = 13.sp) }
                            OutlinedButton({ hapus = s }, Modifier.weight(1f).height(38.dp),
                                shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(0.dp)) { Text("Hapus", fontSize = 13.sp, color = Color(0xFFB3261E)) }
                        }
                    }
                }
            }
        }
        Step("5. Pengaturan") {
            OutlinedTextField(pinBaru, { if (it.length <= 8) pinBaru = it.filter(Char::isDigit) }, label = { Text("PIN guru baru (4–8 angka)") },
                modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            BigBtn("Simpan PIN Baru") { if (pinBaru.length < 4) toast("PIN minimal 4 angka") else { setPin(ctx, pinBaru); pinBaru = ""; toast("PIN berhasil diganti") } }
            BigBtn("Reset Akses Ujian di HP ini", outline = true) {
                ctx.getSharedPreferences("akses", 0).edit().clear().apply(); toast("Semua ujian dapat diikuti kembali di HP ini")
            }
        }
    }
    edit?.let { s -> EditSoal(s, onSave = { n -> simpanSoal(ctx, n, null); daftar = loadSoal(ctx); edit = null; toast("Perubahan disimpan") }, onDismiss = { edit = null }) }
    hapus?.let { s -> AlertDialog(onDismissRequest = { hapus = null },
        title = { Text("Hapus Soal?", fontWeight = FontWeight.Bold) },
        text = { Text("Soal ${s.mapel} • ${s.kelas} akan dihapus dari daftar.") },
        confirmButton = { TextButton({ hapusSoal(ctx, s); daftar = loadSoal(ctx); hapus = null }) { Text("Ya, Hapus", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton({ hapus = null }) { Text("Batal") } }) }
}
