package xyz.jeng.jengtube.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import xyz.jeng.jengtube.data.VideoItem
import xyz.jeng.jengtube.data.mixSeed
import xyz.jeng.jengtube.data.watchUrl

class PlayingPlaylistTest {
    private fun video(id: String) = VideoItem(watchUrl(id), id, id, null, "", null, null, -1, 0, null, false)
    private fun videos(vararg ids: String) = ids.map(::video)
    private fun playlist(vararg ids: String, start: String? = null, shuffle: Boolean = false) =
        PlayingPlaylist.of("PL1", "List", videos(*ids), start, shuffle)!!

    private val PlayingPlaylist.ids get() = items.map { it.id }

    @Test
    fun movesThroughTheList() {
        val p = playlist("a", "b", "c", start = "b")
        assertEquals("a", p.previous?.id)
        assertEquals("c", p.next?.id)
        assertNull(p.at("c").next)
        assertEquals("a", p.at("c").copy(loop = true).next?.id)
        // A video from the queue doesn't lose the place.
        assertEquals("c", p.at("other").next?.id)
    }

    @Test
    fun oneVideoDoesNotLoopOntoItself() = assertNull(playlist("a").copy(loop = true).next)

    @Test
    fun shuffleKeepsTheCurrentVideoAndCanBeUndone() {
        val p = playlist("a", "b", "c", "d", start = "c")
        val shuffled = p.withShuffle(true)
        assertEquals("c", shuffled.current?.id)
        assertEquals(0, shuffled.index)
        assertEquals(p.ids.toSet(), shuffled.ids.toSet())
        assertEquals(p, shuffled.withShuffle(false))
    }

    @Test
    fun theListTakesThePlaceOfItsFirstVideo() {
        val waiting = PlayingPlaylist("RDa", "Mix", videos("b"), seedId = "b", loading = true)
        val p = waiting.loaded("Mix - b", videos("a", "b", "c"), Page("next"))
        assertEquals("c", p.next?.id)
        assertEquals("Mix - b", p.title)
        assertTrue(p.runningOut)
        assertEquals(listOf("b", "x"), waiting.loaded("", videos("x"), null).ids)
    }

    @Test
    fun moreVideosWithoutRepeats() {
        val p = playlist("a", "b").copy(more = Page("1")).extended(videos("b", "c"), Page("2"))
        assertEquals(listOf("a", "b", "c"), p.ids)
        assertTrue(p.runningOut)
        assertNull(p.extended(videos("a", "c"), Page("3")).more)
    }

    @Test
    fun theVideoBehindAMix() {
        assertEquals("jNQXAC9IVRw", mixSeed("RDjNQXAC9IVRw"))
        assertEquals("jNQXAC9IVRw", mixSeed("RDMMjNQXAC9IVRw"))
        assertEquals("jNQXAC9IVRw", mixSeed("RDAMVMjNQXAC9IVRw"))
        assertEquals("dQw4w9WgXcQ", mixSeed("RDjNQXAC9IVRw", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDjNQXAC9IVRw"))
        assertNull(mixSeed("RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs"))
    }
}
