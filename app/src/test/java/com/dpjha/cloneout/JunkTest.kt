package com.dpjha.cloneout

import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.RemoteFile
import com.dpjha.cloneout.data.kindOfExtension
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the lists tick for the user, and what they must never tick. */
class JunkTest {
    private val now = 1_700_000_000_000L
    private val wa = "Android/media/com.whatsapp/WhatsApp/Media"

    private fun file(path: String, days: Int): MediaFile {
        val name = path.substringAfterLast('/')
        return MediaFile("/sd/$path", name, 100L shl 20, kindOfExtension(name.substringAfterLast('.', "")), now - days * 86_400_000L, path.substringBeforeLast('/', ""))
    }
    private fun CleanType.why(path: String, days: Int) = junkReason(file(path, days), now)

    private fun group(vararg f: MediaFile) = DuplicateGroup(f[0].size, f.toList())

    @Test fun screenshotsGoByAge() {
        assertEquals("Old screenshot", CleanType.SCREENSHOTS.why("Pictures/Screenshots/a.png", 31))
        assertNull(CleanType.SCREENSHOTS.why("Pictures/Screenshots/a.png", 29))
        assertNull("no date", CleanType.SCREENSHOTS.junkReason(file("Pictures/Screenshots/a.png", 1).copy(dateModified = 0), now))
    }

    @Test fun largeFilesThatCameFromElsewhereGo() {
        val large = CleanType.LARGE
        assertEquals("Old download", large.why("Download/film.mkv", 91))
        assertNull("not watched yet", large.why("Download/film.mkv", 60))
        assertEquals("Old chat file", large.why("$wa/WhatsApp Video/VID.mp4", 91))
        assertEquals("Old chat file", large.why("Telegram/Telegram Video/x.mp4", 91))
        assertEquals("Old installer", large.why("Documents/game.apk", 31))
        assertNull("just downloaded", large.why("Download/game.apk", 2))
        assertEquals("Old screen recording", large.why("Movies/Screen recordings/x.mp4", 31))
        assertEquals("as the cloud names it", "Old download", large.why("My Drive/Downloads/film.mp4", 400))
    }

    @Test fun videosMadeHereGoAfterAYear_inACloudTheyStay() {
        val large = CleanType.LARGE
        assertEquals("Over 1 year old", large.why("DCIM/Camera/VID.mp4", 366))
        assertNull("this year's", large.why("DCIM/Camera/VID.mp4", 364))
        assertNull("only the word in a name", large.why("My downloads of 2019/a.mp4", 200))
        assertNull(large.junkReason(file("My Drive/Family/VID.mp4", 3_000).copy(remote = RemoteFile("x", "1", null, null)), now))
    }

    @Test fun whatMayMatterIsNeverTickedForItsAge() {
        for (path in listOf(
            "Download/thesis.pdf", "Download/takeout.zip", "Download/photo.jpg", "Download/disk.iso",
            "Download/app.aab", "$wa/WhatsApp Documents/contract.pdf", "Music/mix.mp3"
        )) assertNull(path, CleanType.LARGE.why(path, 3_000))
        assertNull(CleanType.OLD_SENT.why("$wa/WhatsApp Documents/contract.pdf", 3_000))
        assertNull("sent yesterday", CleanType.OLD_SENT.why("$wa/WhatsApp Images/Sent/a.jpg", 1))
        assertEquals("Old chat file", CleanType.OLD_SENT.why("$wa/WhatsApp Voice Notes/a.opus", 91))
    }

    @Test fun copiesAreTickedAsAmongTheDuplicates_andOneStays() {
        val keep = file("Download/a.mp4", 400)
        val copy = file("DCIM/Camera/a.mp4", 1)
        val shared = file("Download/shared.mp4", 400)
        val picks = CleanType.LARGE.junk(listOf(keep, copy, shared), listOf(group(keep, copy)), setOf(copy.path), setOf(shared.path), now)
        assertEquals(setOf(copy.path), picks)
        assertEquals("the other one went: this is the last", emptySet<String>(), CleanType.LARGE.tickedAfter(setOf(keep.path), picks, listOf(group(keep, copy)), now))
        assertEquals("both picked there: neither here", emptySet<String>(), CleanType.LARGE.junk(listOf(keep, copy), listOf(group(keep, copy)), setOf(keep.path, copy.path), now = now))
    }

    @Test fun anOldScreenshotGoesEvenIfACopyOfItIsKeptElsewhere() {
        val shot = file("Pictures/Screenshots/a.png", 100)
        assertEquals(setOf(shot.path), CleanType.SCREENSHOTS.junk(listOf(shot), listOf(group(shot, file("Download/a.png", 1))), now = now))
    }
}
