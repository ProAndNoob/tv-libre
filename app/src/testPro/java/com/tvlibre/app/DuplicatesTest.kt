package com.tvlibre.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DuplicatesTest {
    @Test
    fun sameChannelOnSeveralServers() {
        assertEquals(ProGroups.dupKey("TF1"), ProGroups.dupKey("TF1 HD"))
        assertEquals(ProGroups.dupKey("TF1 HD"), ProGroups.dupKey("TF1 FHD (backup)"))
        assertNotEquals(ProGroups.dupKey("France 2"), ProGroups.dupKey("France 3"))
        assertEquals(ProGroups.dupKey("الجزائرية الأولى HD"), ProGroups.dupKey("الجزائرية الأولى"))
        // Deux chaînes arabes différentes avec « HD » ne se confondent pas.
        assertNotEquals(ProGroups.dupKey("الشروق HD"), ProGroups.dupKey("النهار HD"))
    }

    @Test
    fun deletedServerNotReimportedFromTvLibre() {
        val store = ProStore(ApplicationProvider.getApplicationContext())
        val url = "http://mort.example:8080/get.php?username=a&password=b&type=m3u_plus"
        val data = Transfer.Data(listOf(Transfer.Item("Mort", url = url)), listOf(Transfer.Item("📝 Sport", m3u = "#EXTM3U\n#EXTINF:-1,A\nhttp://a.example/a.m3u8\n")), emptyList())
        store.merge(data)
        val p = store.playlists.first { it.url == url }
        val f = store.playlists.first { it.name == "📝 Sport" }
        store.remove(p.id); store.remove(f.id)
        store.merge(data)
        assertTrue(store.playlists.none { it.url == url || it.name == "📝 Sport" })
        // Rajouté à la main : il revient.
        store.add(ProStore.Playlist(store.newId(), "Mort", url))
        assertTrue(store.playlists.any { it.url == url })
        assertTrue(url !in store.removedUrls)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneRelayTest {
    @Test
    fun ntfyLines() {
        val text = PhoneRelay.parse("""{"id":"a1","time":1,"event":"message","topic":"t","message":"http://s.example/l.m3u"}""")!!
        assertEquals("a1", text.id)
        assertEquals("http://s.example/l.m3u", text.text)
        assertEquals(null, text.attachmentUrl)
        val file = PhoneRelay.parse("""{"id":"b2","event":"message","message":"You received a file: x.m3u","attachment":{"name":"x.m3u","size":10,"url":"https://ntfy.sh/file/b2.m3u"}}""")!!
        assertEquals("https://ntfy.sh/file/b2.m3u", file.attachmentUrl)
        assertEquals("x.m3u", file.attachmentName)
        assertEquals(null, PhoneRelay.parse("""{"id":"c","event":"open"}"""))
        assertEquals(null, PhoneRelay.parse("pas du json"))
        val r = PhoneRelay(java.io.File("/tmp")) { }
        assertTrue(r.url.startsWith(PhoneRelay.PAGE + "#t=tvlibre-envoi-") && r.topic.length == 30)
    }
}
