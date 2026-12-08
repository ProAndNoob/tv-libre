import com.tvlibre.app.*
fun main(args: Array<String>) {
    val names = listOf("TF1","France 2","France 3","France 4","France 5","M6","Arte","C8","W9","TMC","TFX","NRJ 12","LCP","BFMTV","CNews","LCI","franceinfo","Gulli","TV5Monde","France 24","Canal Algérie","A3 Algérie","Echorouk TV","Ennahar TV","El Bilad","Al Jazeera","Al Jazeera English","MBC 1","MBC 4","Al Arabiya","Sky News Arabia","Al Aoula","2M","Watania 1","Saudi Quran TV","Sharjah Sports","RTBF La Une","Tipik","RTS 1","RTS 2","TVA","Ici Radio-Canada Télé","Euronews","BBC One","Dubai TV","Abu Dhabi TV")
    val ch = names.map { Channel(it, "u/$it") }
    val w = Epg.wanted(ch)
    val out = HashMap<String, MutableList<Prog>>()
    val owners = HashMap<String, String>()
    val now = System.currentTimeMillis()
    for (f in args) {
        val t0 = System.currentTimeMillis()
        val n = Archive.stream(java.io.File(f).inputStream().buffered()).reader().buffered(1 shl 16).use { Epg.parse(it, w, now - 6*3600_000L, now + 4*86400_000L, out, owners, f) }
        println("::notice title=parse $f::$n programmes en ${System.currentTimeMillis()-t0} ms, mem=${(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1_000_000} Mo")
    }
    Epg.data = Epg.finish(out)
    val ok = ch.filter { Epg.progs(it).isNotEmpty() }.map { c -> c.name + "=" + Epg.title(Epg.nowNext(c).first ?: Epg.nowNext(c).second) }
    val ko = ch.filter { Epg.progs(it).isEmpty() }.map { it.name }
    println("::notice title=trouvées ${ok.size}/${ch.size}::" + ok.joinToString(" | "))
    println("::notice title=manquantes::" + ko.joinToString(", "))
}
