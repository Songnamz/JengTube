package xyz.jeng.jengtube.i18n

import android.content.Context
import android.content.Intent
import java.util.Locale

/**
 * The app's language: English text in the code is looked up in [TH] when Thai is on.
 * Chosen in Settings (System / English / Thai); changing it restarts the app.
 */
object I18n {
    const val SYSTEM = "system"
    const val ENGLISH = "en"
    const val THAI = "th"
    private const val PREFS = "language"

    @Volatile
    var thai: Boolean = Locale.getDefault().language == "th"
        private set

    var choice: String = SYSTEM
        private set

    fun init(context: Context) {
        choice = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lang", SYSTEM) ?: SYSTEM
        thai = when (choice) {
            THAI -> true
            ENGLISH -> false
            else -> Locale.getDefault().language == "th"
        }
    }

    /** Saves the choice and restarts the app so every screen uses it. */
    fun set(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lang", value).commit()
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }

    /** Language tag for voice search. */
    val speechTag: String? get() = when {
        thai -> "th-TH"
        choice == ENGLISH -> "en-US"
        else -> null
    }

    fun t(en: String): String = if (thai) TH[en] ?: en else en
}

fun tr(en: String): String = I18n.t(en)

fun tr(en: String, vararg args: Any?): String = String.format(Locale.US, I18n.t(en), *args)

private val TH: Map<String, String> = mapOf(
    // Tabs and bars
    "Home" to "หน้าแรก",
    "Subscriptions" to "การติดตาม",
    "Notifications" to "การแจ้งเตือน",
    "You" to "คุณ",
    "Search" to "ค้นหา",
    "Settings" to "การตั้งค่า",
    "Back" to "กลับ",
    "For you" to "สำหรับคุณ",
    "Thai Hits" to "เพลงฮิตไทย",
    "Music" to "เพลง",
    "Gaming" to "เกม",
    "Movies & shows" to "ภาพยนตร์และรายการ",
    "Podcasts" to "พอดแคสต์",
    "Live" to "สด",
    "LIVE" to "สด",

    // Common
    "OK" to "ตกลง",
    "Cancel" to "ยกเลิก",
    "Close" to "ปิด",
    "Retry" to "ลองอีกครั้ง",
    "Can't reach YouTube. Trying again when the connection is back." to "เชื่อมต่อ YouTube ไม่ได้ จะลองใหม่เมื่อเชื่อมต่ออินเทอร์เน็ตได้อีกครั้ง",
    "Can't reach YouTube. Check your internet connection." to "เชื่อมต่อ YouTube ไม่ได้ โปรดตรวจสอบการเชื่อมต่ออินเทอร์เน็ต",
    "Try again" to "ลองอีกครั้ง",
    "Delete" to "ลบ",
    "Remove" to "นำออก",
    "Done" to "เสร็จ",
    "Clear" to "ล้าง",
    "Copy" to "คัดลอก",
    "Copied" to "คัดลอกแล้ว",
    "Copy all" to "คัดลอกทั้งหมด",
    "Show all" to "ดูทั้งหมด",
    "Loading…" to "กำลังโหลด…",
    "Later" to "ภายหลัง",
    "Name" to "ชื่อ",
    "Off" to "ปิด",
    "Auto" to "อัตโนมัติ",
    "Normal" to "ปกติ",
    "Not available" to "ไม่มี",
    "Unknown error" to "ข้อผิดพลาดที่ไม่ทราบสาเหตุ",
    "unknown error" to "ข้อผิดพลาดที่ไม่ทราบสาเหตุ",
    "Failed" to "ล้มเหลว",
    "Pull down to refresh." to "ดึงลงเพื่อรีเฟรช",
    "Nothing here right now" to "ยังไม่มีอะไรตอนนี้",
    "Couldn't load videos" to "โหลดวิดีโอไม่ได้",
    "No videos" to "ไม่มีวิดีโอ",
    "No videos yet" to "ยังไม่มีวิดีโอ",
    "No videos here yet" to "ยังไม่มีวิดีโอที่นี่",
    "Videos" to "วิดีโอ",
    "Audio" to "เสียง",
    "%d videos" to "%d วิดีโอ",
    "%s videos" to "%s วิดีโอ",

    // Home
    "YouTube's recommendations aren't available right now. Trending music for now." to
        "ตอนนี้โหลดวิดีโอแนะนำจาก YouTube ไม่ได้ แสดงเพลงมาแรงไปก่อน",
    "Watch a few videos and this becomes your own feed. Trending music for now." to
        "ดูวิดีโอสักสองสามรายการ แล้วหน้านี้จะเป็นฟีดของคุณเอง ตอนนี้แสดงเพลงยอดนิยมไปก่อน",
    "Couldn't load recommendations. Pull down to try again." to "โหลดวิดีโอแนะนำไม่ได้ ดึงลงเพื่อลองอีกครั้ง",

    // Account
    "Sign in with Google" to "ลงชื่อเข้าใช้ด้วย Google",
    "Couldn't sign in" to "ลงชื่อเข้าใช้ไม่ได้",
    "Sign in with Google to %s" to "ลงชื่อเข้าใช้ด้วย Google เพื่อ%s",
    "rate videos" to "กดชอบวิดีโอ",
    "save to playlists" to "บันทึกลงเพลย์ลิสต์",
    "subscribe" to "ติดตามช่อง",
    "Couldn't find this channel" to "ไม่พบช่องนี้",
    "Saved to %s" to "บันทึกลงใน %s แล้ว",
    "Save to playlist" to "บันทึกลงเพลย์ลิสต์",
    "New playlist" to "เพลย์ลิสต์ใหม่",
    "Create (private)" to "สร้าง (ส่วนตัว)",
    "Signed in with Google" to "ลงชื่อเข้าใช้ด้วย Google แล้ว",
    "Switch account" to "สลับบัญชี",
    "View channel" to "ดูช่อง",
    "Accounts" to "บัญชี",
    "Current account" to "บัญชีปัจจุบัน",
    "Add account" to "เพิ่มบัญชี",
    "Sign out" to "ออกจากระบบ",
    "Sign out of %s" to "ออกจากระบบ %s",
    "Signing in…" to "กำลังลงชื่อเข้าใช้…",
    "Sign in with Google first (Settings > Account)." to "ลงชื่อเข้าใช้ด้วย Google ก่อน (การตั้งค่า > บัญชี)",
    "No connection to Google." to "เชื่อมต่อ Google ไม่ได้",
    "Today's YouTube API quota is used up. It resets at midnight Pacific time." to
        "โควตา YouTube API ของวันนี้หมดแล้ว จะรีเซ็ตตอนเที่ยงคืนตามเวลาแปซิฟิก",
    "Already subscribed." to "ติดตามอยู่แล้ว",
    "That playlist can't be opened." to "เปิดเพลย์ลิสต์นี้ไม่ได้",

    // Channel
    "Couldn't open this channel" to "เปิดช่องนี้ไม่ได้",
    "Subscribed" to "ติดตามแล้ว",
    "Subscribe" to "ติดตาม",

    // Library (You)
    "History" to "ประวัติ",
    "Videos you watch show up here, and continue where you left off." to "วิดีโอที่คุณดูจะแสดงที่นี่ และดูต่อจากที่ค้างไว้ได้",
    "Playlists" to "เพลย์ลิสต์",
    "Liked videos" to "วิดีโอที่ชอบ",
    "Videos you liked" to "วิดีโอที่คุณกดชอบ",
    "See your liked videos and playlists here" to "ดูวิดีโอที่ชอบและเพลย์ลิสต์ของคุณที่นี่",
    "Downloads" to "การดาวน์โหลด",
    "%1\$d saved · %2\$d downloading" to "บันทึกแล้ว %1\$d · กำลังดาวน์โหลด %2\$d",
    "%d downloading" to "กำลังดาวน์โหลด %d",
    "%d saved" to "บันทึกแล้ว %d",
    "Watch videos without internet" to "ดูวิดีโอได้โดยไม่ต้องใช้อินเทอร์เน็ต",
    "Saved in Music/JengTube" to "บันทึกไว้ใน Music/JengTube",
    "Couldn't load playlists" to "โหลดเพลย์ลิสต์ไม่ได้",
    "Clear history" to "ล้างประวัติ",
    "No watch history" to "ไม่มีประวัติการดู",
    "Couldn't open this playlist" to "เปิดเพลย์ลิสต์นี้ไม่ได้",

    // Downloads
    "Downloaded audio" to "เสียงที่ดาวน์โหลด",
    "Downloaded videos" to "วิดีโอที่ดาวน์โหลด",
    "No audio downloads" to "ยังไม่มีเสียงที่ดาวน์โหลด",
    "No video downloads" to "ยังไม่มีวิดีโอที่ดาวน์โหลด",
    "Tap Download under a video and choose Audio only. It's saved in Music/JengTube." to
        "แตะ ดาวน์โหลด ใต้วิดีโอแล้วเลือก เสียงเท่านั้น ไฟล์จะบันทึกไว้ใน Music/JengTube",
    "Tap Download under a video to watch it without internet." to "แตะ ดาวน์โหลด ใต้วิดีโอเพื่อดูได้โดยไม่ต้องใช้อินเทอร์เน็ต",
    "Waiting…" to "กำลังรอ…",
    "Downloading · %d%%" to "กำลังดาวน์โหลด · %d%%",
    "Failed: %s" to "ล้มเหลว: %s",
    "Download" to "ดาวน์โหลด",
    "Downloaded" to "ดาวน์โหลดแล้ว",
    "Downloading" to "กำลังดาวน์โหลด",
    "Downloading…" to "กำลังดาวน์โหลด…",
    "Finishing…" to "กำลังเสร็จสิ้น…",
    "Download failed" to "ดาวน์โหลดไม่สำเร็จ",
    "Audio only" to "เสียงเท่านั้น",
    "Music/JengTube on your phone" to "Music/JengTube ในโทรศัพท์",
    "In JengTube (You → Downloads)" to "ใน JengTube (คุณ → การดาวน์โหลด)",
    "Save (a new video quality replaces the saved video):" to "บันทึก (คุณภาพวิดีโอใหม่จะแทนที่วิดีโอที่บันทึกไว้):",
    "Saved" to "บันทึกแล้ว",
    "About %s" to "ประมาณ %s",
    "Video %s" to "วิดีโอ %s",
    "%s saved" to "บันทึก%sแล้ว",
    "%s · waiting…" to "%s · กำลังรอ…",
    "%s · download failed" to "%s · ดาวน์โหลดไม่สำเร็จ",
    "Tap to try again" to "แตะเพื่อลองอีกครั้ง",
    "Videos being saved on the phone" to "วิดีโอที่กำลังบันทึกลงโทรศัพท์",
    "Live streams can't be downloaded" to "ดาวน์โหลดไลฟ์สดไม่ได้",
    "No downloadable audio for this video" to "วิดีโอนี้ไม่มีเสียงที่ดาวน์โหลดได้",
    "No downloadable video for this quality" to "ไม่มีวิดีโอที่ดาวน์โหลดได้ในคุณภาพนี้",
    "This stream can't be downloaded" to "ดาวน์โหลดสตรีมนี้ไม่ได้",

    // Notifications
    "New videos from your channels" to "วิดีโอใหม่จากช่องของคุณ",
    "Sign in with Google and JengTube checks your subscriptions every couple of hours, and lets you know when they upload." to
        "ลงชื่อเข้าใช้ด้วย Google แล้ว JengTube จะตรวจช่องที่คุณติดตามทุก ๆ สองสามชั่วโมง และแจ้งเมื่อมีวิดีโอใหม่",
    "Checking your channels…" to "กำลังตรวจช่องของคุณ…",
    "No new videos" to "ไม่มีวิดีโอใหม่",
    "New uploads from channels you subscribe to show up here. Pull down to check now." to
        "วิดีโอใหม่จากช่องที่คุณติดตามจะแสดงที่นี่ ดึงลงเพื่อตรวจตอนนี้",
    "%d min ago" to "%d นาทีที่แล้ว",
    "%d h ago" to "%d ชม. ที่แล้ว",
    "%d d ago" to "%d วันที่แล้ว",
    "%d new videos" to "วิดีโอใหม่ %d รายการ",
    "New videos" to "วิดีโอใหม่",
    "New uploads from channels you subscribe to" to "วิดีโอใหม่จากช่องที่คุณติดตาม",

    // Search
    "Search YouTube" to "ค้นหาใน YouTube",
    "Voice search isn't available on this phone" to "โทรศัพท์นี้ใช้การค้นหาด้วยเสียงไม่ได้",
    "Search with your voice" to "ค้นหาด้วยเสียง",
    "Search failed" to "ค้นหาไม่สำเร็จ",
    "No results" to "ไม่พบผลลัพธ์",
    "Try different words or filters." to "ลองใช้คำหรือตัวกรองอื่น",
    "Showing results for \"%s\"" to "แสดงผลลัพธ์สำหรับ \"%s\"",
    "Fill in" to "ใส่ในช่องค้นหา",
    "Channels" to "ช่อง",
    "Any length" to "ทุกความยาว",
    "Under 4 minutes" to "ไม่ถึง 4 นาที",
    "4–20 minutes" to "4–20 นาที",
    "Over 20 minutes" to "มากกว่า 20 นาที",
    "Any time" to "ทุกเวลา",
    "Last hour" to "ชั่วโมงที่แล้ว",
    "Today" to "วันนี้",
    "This week" to "สัปดาห์นี้",
    "This month" to "เดือนนี้",
    "This year" to "ปีนี้",
    "Relevance" to "ความเกี่ยวข้อง",
    "Upload date" to "วันที่อัปโหลด",
    "View count" to "จำนวนการดู",
    "Rating" to "คะแนน",
    "Filters" to "ตัวกรอง",
    "Filters · %d" to "ตัวกรอง · %d",
    "Search filters" to "ตัวกรองการค้นหา",
    "Apply" to "ใช้",
    "Reset" to "รีเซ็ต",
    "Type" to "ประเภท",
    "Duration" to "ความยาว",
    "Sort by" to "จัดเรียงตาม",
    "Duration and upload date apply to videos only." to "ความยาวและวันที่อัปโหลดใช้กับวิดีโอเท่านั้น",
    "Playlist" to "เพลย์ลิสต์",

    // Settings
    "Playback" to "การเล่น",
    "Default quality" to "คุณภาพเริ่มต้น",
    "Background play" to "เล่นในพื้นหลัง",
    "Keep playing with the screen off or in another app" to "เล่นต่อเมื่อปิดหน้าจอหรือเปิดแอปอื่น",
    "Autoplay" to "เล่นอัตโนมัติ",
    "Play the next video from \"Up next\" when one finishes" to "เล่นวิดีโอถัดไปจาก \"รายการถัดไป\" เมื่อวิดีโอจบ",
    "Picture-in-picture" to "ภาพซ้อนภาพ",
    "Shrink the video to a floating window when you press Home" to "ย่อวิดีโอเป็นหน้าต่างลอยเมื่อกดปุ่มหน้าแรก",
    "Skip sponsors" to "ข้ามสปอนเซอร์",
    "Skip parts other viewers marked on SponsorBlock" to "ข้ามช่วงที่ผู้ชมคนอื่นทำเครื่องหมายไว้ใน SponsorBlock",
    "What to skip" to "สิ่งที่จะข้าม",
    "Nothing (only marked on the seek bar)" to "ไม่ข้าม (แสดงบนแถบเวลาเท่านั้น)",
    "Skip automatically" to "ข้ามอัตโนมัติ",
    "Parts you don't skip still show on the seek bar, with a Skip button while they play." to
        "ช่วงที่ไม่ได้ข้ามจะยังแสดงบนแถบเวลา พร้อมปุ่ม ข้าม ขณะเล่น",
    "Data" to "ข้อมูล",
    "Clear search history" to "ล้างประวัติการค้นหา",
    "Search history cleared" to "ล้างประวัติการค้นหาแล้ว",
    "Clear web-player list" to "ล้างรายการเว็บเพลเยอร์",
    "No videos use the web player" to "ไม่มีวิดีโอที่ใช้เว็บเพลเยอร์",
    "%d video(s) always open in the web player" to "วิดีโอ %d รายการเปิดในเว็บเพลเยอร์เสมอ",
    "Web-player list cleared" to "ล้างรายการเว็บเพลเยอร์แล้ว",
    "Clear watch history" to "ล้างประวัติการดู",
    "Also forgets resume positions" to "ลืมตำแหน่งที่ดูค้างไว้ด้วย",
    "Watch history cleared" to "ล้างประวัติการดูแล้ว",
    "Account" to "บัญชี",
    "Subscriptions, likes and playlists are on" to "เปิดใช้การติดตาม การกดชอบ และเพลย์ลิสต์แล้ว",
    "For your subscriptions, liking videos and saving to playlists" to "สำหรับการติดตาม กดชอบวิดีโอ และบันทึกลงเพลย์ลิสต์",
    "Troubleshooting" to "การแก้ปัญหา",
    "Error log" to "บันทึกข้อผิดพลาด",
    "Playback and extraction errors you can copy" to "ข้อผิดพลาดในการเล่นที่คัดลอกได้",
    "Check for updates" to "ตรวจหาอัปเดต",
    "Checking…" to "กำลังตรวจ…",
    "Installed: %s. Updates come from GitHub Releases." to "ติดตั้งอยู่: %s อัปเดตมาจาก GitHub Releases",
    "No errors logged" to "ไม่มีข้อผิดพลาด",
    "If a video fails to play, the details show up here." to "หากวิดีโอเล่นไม่ได้ รายละเอียดจะแสดงที่นี่",
    "Tap to copy full details" to "แตะเพื่อคัดลอกรายละเอียดทั้งหมด",
    "Language" to "ภาษา",
    "System default" to "ตามระบบ",
    "The app restarts to change the language." to "แอปจะรีสตาร์ตเพื่อเปลี่ยนภาษา",

    // SponsorBlock categories and badge
    "Sponsor" to "สปอนเซอร์",
    "Unpaid / self promotion" to "โปรโมตตัวเอง / ไม่ได้รับค่าจ้าง",
    "Interaction reminder (subscribe)" to "การเตือนให้กดติดตาม",
    "Intro / intermission" to "ช่วงเปิด / ช่วงพัก",
    "Endcards / credits" to "ช่วงท้าย / เครดิต",
    "Preview / recap" to "ตัวอย่าง / สรุป",
    "Non-music part of a music video" to "ช่วงที่ไม่ใช่เพลงในมิวสิกวิดีโอ",
    "Filler tangent / jokes" to "ช่วงนอกเรื่อง / มุก",
    "Skipped %s" to "ข้าม%sแล้ว",
    "Skip %s" to "ข้าม%s",
    "UNDO" to "เลิกทำ",
    "sponsor" to "สปอนเซอร์",
    "self promotion" to "การโปรโมตตัวเอง",
    "reminder" to "การเตือน",
    "intro" to "ช่วงเปิด",
    "credits" to "เครดิต",
    "preview" to "ตัวอย่าง",
    "non-music part" to "ช่วงที่ไม่ใช่เพลง",
    "filler" to "ช่วงนอกเรื่อง",
    "segment" to "ช่วงนี้",

    // Subscriptions
    "Your subscriptions" to "ช่องที่คุณติดตาม",
    "Sign in with Google to see the newest videos from channels you subscribe to. Shorts and live streams are left out." to
        "ลงชื่อเข้าใช้ด้วย Google เพื่อดูวิดีโอล่าสุดจากช่องที่คุณติดตาม (ไม่รวม Shorts และไลฟ์สด)",
    "Couldn't load subscriptions" to "โหลดการติดตามไม่ได้",

    // Comments
    "Comments" to "ความคิดเห็น",
    "Comments are turned off" to "ปิดความคิดเห็นอยู่",
    "Couldn't load comments. Tap to try again." to "โหลดความคิดเห็นไม่ได้ แตะเพื่อลองอีกครั้ง",
    "Couldn't load comments. Try again" to "โหลดความคิดเห็นไม่ได้ ลองอีกครั้ง",
    "Live chat" to "แชทสด",
    "No messages yet" to "ยังไม่มีข้อความ",
    "Live chat is turned off" to "ปิดแชทสดอยู่",
    "Couldn't load the live chat. Trying again…" to "โหลดแชทสดไม่ได้ กำลังลองอีกครั้ง…",
    "Latest messages" to "ข้อความล่าสุด",
    "No comments yet" to "ยังไม่มีความคิดเห็น",
    "1 reply" to "การตอบกลับ 1 รายการ",
    "%s replies" to "การตอบกลับ %s รายการ",
    "Show more replies" to "แสดงการตอบกลับเพิ่มเติม",
    "Hide replies" to "ซ่อนการตอบกลับ",
    "Pinned" to "ปักหมุดไว้",
    "Hearted by the creator" to "ผู้สร้างกดหัวใจ",

    // Player
    "Play or pause" to "เล่นหรือหยุดชั่วคราว",
    "Next" to "ถัดไป",
    "Previous" to "ก่อนหน้า",
    "Minimize" to "ย่อ",
    "Back 10 seconds" to "ย้อนกลับ 10 วินาที",
    "Forward 10 seconds" to "ข้ามไป 10 วินาที",
    "Fullscreen" to "เต็มหน้าจอ",
    "This video couldn't play" to "เล่นวิดีโอนี้ไม่ได้",
    "This video is for channel members only." to "วิดีโอนี้สำหรับสมาชิกของช่องเท่านั้น",
    "This video has to be bought or needs YouTube Premium." to "วิดีโอนี้ต้องซื้อหรือต้องใช้ YouTube Premium",
    "YouTube asks you to sign in to confirm your age for this video." to "YouTube ให้ลงชื่อเข้าใช้เพื่อยืนยันอายุก่อนดูวิดีโอนี้",
    "This video is private." to "วิดีโอนี้เป็นวิดีโอส่วนตัว",
    "This video isn't available in your country." to "วิดีโอนี้ไม่มีให้ดูในประเทศของคุณ",
    "This video's channel was taken down." to "ช่องของวิดีโอนี้ถูกปิดไปแล้ว",
    "Web player" to "เว็บเพลเยอร์",
    "Quality" to "คุณภาพ",
    "Playback speed" to "ความเร็วในการเล่น",
    "Captions" to "คำบรรยาย",
    "Loop video" to "เล่นวนวิดีโอ",
    "On: this video repeats" to "เปิด: เล่นวิดีโอนี้ซ้ำ",
    "Try native player" to "ลองใช้เพลเยอร์ของแอป",
    "Play this video with JengTube's own player again" to "เล่นวิดีโอนี้ด้วยเพลเยอร์ของ JengTube อีกครั้ง",
    "Play with web player" to "เล่นด้วยเว็บเพลเยอร์",
    "Use YouTube's own player for this video from now on" to "ใช้เพลเยอร์ของ YouTube กับวิดีโอนี้ต่อจากนี้",
    "Chosen manually" to "เลือกเอง",
    "The downloaded file couldn't play: %s" to "เล่นไฟล์ที่ดาวน์โหลดไม่ได้: %s",

    // Video page
    "Show less" to "แสดงน้อยลง",
    "...more" to "...เพิ่มเติม",
    "Like" to "ชอบ",
    "Save" to "บันทึก",
    "Share" to "แชร์",
    "Share video" to "แชร์วิดีโอ",
    "Chapters" to "บท",
    "Up next" to "รายการถัดไป",
    "Playing in web player" to "กำลังเล่นในเว็บเพลเยอร์",
    "Try native" to "ลองเพลเยอร์ของแอป",

    // Updates
    "Update available" to "มีอัปเดต",
    "JengTube %s is ready." to "JengTube %s พร้อมแล้ว",
    "Update" to "อัปเดต",
    "Downloading update" to "กำลังดาวน์โหลดอัปเดต",
    "Installing" to "กำลังติดตั้ง",
    "Confirm on the next screen if Android asks. JengTube restarts when it's done." to
        "ยืนยันในหน้าจอถัดไปหาก Android ถาม JengTube จะรีสตาร์ตเมื่อเสร็จ",
    "One-time permission" to "อนุญาตครั้งเดียว",
    "To install updates itself, JengTube needs \"Install unknown apps\". Turn it on, then come back; the update continues." to
        "JengTube ต้องใช้สิทธิ์ \"ติดตั้งแอปที่ไม่รู้จัก\" เพื่อติดตั้งอัปเดตเอง เปิดสิทธิ์แล้วกลับมา การอัปเดตจะดำเนินต่อ",
    "Open settings" to "เปิดการตั้งค่า",
    "Update failed" to "อัปเดตไม่สำเร็จ",
    "Up to date" to "เป็นเวอร์ชันล่าสุด",
    "You have the latest JengTube." to "คุณใช้ JengTube เวอร์ชันล่าสุดแล้ว",
    "Install cancelled" to "ยกเลิกการติดตั้งแล้ว",
    "Install failed (%s)" to "ติดตั้งไม่สำเร็จ (%s)",
    "GitHub is limiting requests from this network right now. Try again in a while." to
        "GitHub กำลังจำกัดคำขอจากเครือข่ายนี้ ลองอีกครั้งในภายหลัง",
    "No release found on GitHub." to "ไม่พบเวอร์ชันบน GitHub",
    "More" to "เพิ่มเติม",
    "Play next" to "เล่นถัดไป",
    "Plays next" to "จะเล่นเป็นรายการถัดไป",
    "Add to queue" to "เพิ่มลงในคิว",
    "Added to queue" to "เพิ่มลงในคิวแล้ว",
    "Queue" to "คิว",
    "Move up" to "เลื่อนขึ้น",
    "Move down" to "เลื่อนลง",
    "Send error reports" to "ส่งรายงานข้อผิดพลาด",
    "Errors and crashes go to the developer so they can be fixed. No account details are sent." to
        "ส่งข้อผิดพลาดและการแครชให้ผู้พัฒนาเพื่อแก้ไข ไม่มีการส่งข้อมูลบัญชี",
    "Continue watching" to "ดูต่อ",
    "Not interested" to "ไม่สนใจ",
    "Don't recommend channel" to "ไม่ต้องแนะนำช่องนี้",
    "You won't see this video again" to "จะไม่แสดงวิดีโอนี้อีก",
    "You won't see this channel in recommendations" to "จะไม่แนะนำช่องนี้อีก",
    "Play all" to "เล่นทั้งหมด",
    "Shuffle" to "สุ่มเล่น",
    "Share at %s" to "แชร์ที่ %s",
    "Share from the start" to "แชร์ตั้งแต่ต้น",
    "Block channel" to "บล็อกช่อง",
    "Unblock channel" to "เลิกบล็อกช่อง",
    "Unblock" to "เลิกบล็อก",
    "Blocked %s. Undo in Settings > Blocked and hidden." to "บล็อก %s แล้ว ยกเลิกได้ที่ การตั้งค่า > บล็อกและซ่อน",
    "You blocked this channel" to "คุณบล็อกช่องนี้แล้ว",
    "Its videos are hidden everywhere in JengTube." to "วิดีโอของช่องนี้จะถูกซ่อนทุกที่ใน JengTube",
    "Blocked and hidden" to "บล็อกและซ่อน",
    "Nothing blocked or hidden" to "ไม่มีรายการที่บล็อกหรือซ่อน",
    "%d blocked channel(s), %d channel(s) not recommended, %d video(s) not interested" to
        "บล็อก %d ช่อง, ไม่แนะนำ %d ช่อง, ไม่สนใจ %d วิดีโอ",
    "Clear all" to "ล้างทั้งหมด",
    "Clear all?" to "ล้างทั้งหมด?",
    "Blocked channels and everything marked Not interested can show up again." to
        "ช่องที่บล็อกและทุกอย่างที่ทำเครื่องหมายว่าไม่สนใจจะแสดงได้อีกครั้ง",
    "Use the ⋮ menu on a video to block its channel or mark it Not interested." to
        "ใช้เมนู ⋮ บนวิดีโอเพื่อบล็อกช่องหรือทำเครื่องหมายว่าไม่สนใจ",
    "Blocked channels" to "ช่องที่บล็อก",
    "Hidden everywhere: Home, Search, Subscriptions, Up next and autoplay." to
        "ซ่อนทุกที่: หน้าแรก ค้นหา การติดตาม วิดีโอถัดไป และเล่นอัตโนมัติ",
    "Channels not recommended" to "ช่องที่ไม่ต้องแนะนำ",
    "Kept out of Home and Up next, but still found in Search." to "ไม่แสดงในหน้าแรกและวิดีโอถัดไป แต่ยังค้นหาได้",
    "Unknown channel" to "ไม่ทราบชื่อช่อง",
    "Video %s" to "วิดีโอ %s",
    "Back up to a file" to "สำรองข้อมูลเป็นไฟล์",
    "Settings, watch history, searches, and blocked and hidden channels and videos" to
        "การตั้งค่า ประวัติการดู การค้นหา และช่องและวิดีโอที่บล็อกหรือซ่อน",
    "Restore from a file" to "กู้คืนจากไฟล์",
    "Adds a backup to what's on this phone. Nothing is deleted." to "เพิ่มข้อมูลจากไฟล์สำรองเข้ากับข้อมูลในเครื่อง ไม่มีอะไรถูกลบ",
    "Backed up %d watched video(s), %d search(es) and %d hidden item(s)" to
        "สำรองวิดีโอที่ดู %d รายการ การค้นหา %d รายการ และรายการที่ซ่อน %d รายการแล้ว",
    "Backup failed: %s" to "สำรองข้อมูลไม่สำเร็จ: %s",
    "Restored: %d new watched video(s), %d new search(es), %d new hidden item(s)" to
        "กู้คืนแล้ว: วิดีโอที่ดูใหม่ %d รายการ การค้นหาใหม่ %d รายการ รายการที่ซ่อนใหม่ %d รายการ",
    "This file isn't a JengTube backup" to "ไฟล์นี้ไม่ใช่ไฟล์สำรองของ JengTube",
    "Restore failed: %s" to "กู้คืนไม่สำเร็จ: %s",
    "Restart" to "เริ่มใหม่",
    "Not now" to "ไว้ทีหลัง",
    "The backup uses %s. Restart the app to switch to it?" to "ไฟล์สำรองใช้ภาษา%s เริ่มแอปใหม่เพื่อเปลี่ยนภาษาไหม",
    "Hidden words" to "คำที่ซ่อน",
    "Videos with any of these words in the title are hidden everywhere: Home, Search, Subscriptions and Up next. Good for spoilers." to "วิดีโอที่มีคำเหล่านี้ในชื่อจะถูกซ่อนทุกที่: หน้าแรก ค้นหา การติดตาม และวิดีโอถัดไป เหมาะสำหรับกันสปอยล์",
    "Add a word" to "เพิ่มคำ",
    "Add" to "เพิ่ม",
    "%d blocked channel(s), %d channel(s) not recommended, %d video(s) not interested, %d hidden word(s)" to "บล็อก %d ช่อง, ไม่แนะนำ %d ช่อง, ไม่สนใจ %d วิดีโอ, ซ่อน %d คำ",
    "%s (translated)" to "%s (แปลอัตโนมัติ)",
    "Thai" to "ไทย",
    "English" to "อังกฤษ",
    "Second captions" to "คำบรรยายที่สอง",
    "Off: show two languages at once" to "ปิด: แสดงสองภาษาพร้อมกัน",
    "Shown under the normal captions, in yellow. Translations are YouTube's own." to "แสดงใต้คำบรรยายปกติเป็นสีเหลือง คำแปลมาจาก YouTube",
    "Search in video" to "ค้นหาในวิดีโอ",
    "Find words said in this video" to "หาคำที่พูดในวิดีโอนี้",
    "This video has no captions to search." to "วิดีโอนี้ไม่มีคำบรรยายให้ค้นหา",
    "Couldn't load the captions: %s" to "โหลดคำบรรยายไม่ได้: %s",
    "%d moment(s)" to "%d ช่วง",
    "Add %s to a group" to "เพิ่ม %s ในกลุ่ม",
    "Each group gets its own feed in Subscriptions. No Google account needed." to "แต่ละกลุ่มมีฟีดของตัวเองในหน้าการติดตาม ไม่ต้องใช้บัญชี Google",
    "%d channel(s)" to "%d ช่อง",
    "New group" to "กลุ่มใหม่",
    "e.g. Thai, Tech, Music" to "เช่น ไทย เทคโนโลยี เพลง",
    "All" to "ทั้งหมด",
    "Edit group" to "แก้ไขกลุ่ม",
    "Add channels with the Add to group button on a channel's page, or long press a channel picture in Subscriptions." to "เพิ่มช่องด้วยปุ่มเพิ่มในกลุ่มในหน้าช่อง หรือกดค้างที่รูปช่องในหน้าการติดตาม",
    "Rename" to "เปลี่ยนชื่อ",
    "Delete group" to "ลบกลุ่ม",
    "Rename group" to "เปลี่ยนชื่อกลุ่ม",
    "Sign in with Google to see the newest videos from channels you subscribe to. Or, without signing in, open any channel and tap Add to group: each group gets its own feed here." to "ลงชื่อเข้าใช้ด้วย Google เพื่อดูวิดีโอใหม่จากช่องที่คุณติดตาม หรือไม่ต้องลงชื่อเข้าใช้ก็ได้: เปิดช่องใดก็ได้แล้วแตะเพิ่มในกลุ่ม แต่ละกลุ่มจะมีฟีดของตัวเองที่นี่",
    "No channels in this group yet" to "ยังไม่มีช่องในกลุ่มนี้",
    "Open a channel and tap Add to group." to "เปิดช่องแล้วแตะเพิ่มในกลุ่ม",
    "Couldn't load this group" to "โหลดกลุ่มนี้ไม่ได้",
    "Add to group" to "เพิ่มในกลุ่ม",
    "In groups: %s" to "อยู่ในกลุ่ม: %s",
    "under 1 min" to "ไม่ถึง 1 นาที",
    "%d min" to "%d นาที",
    "%d h" to "%d ชม.",
    "%d h %d min" to "%d ชม. %d นาที",
    "You've watched %s today, your daily limit." to "วันนี้คุณดูไปแล้ว %s ครบเวลาที่ตั้งไว้ต่อวัน",
    "Watch time" to "เวลาที่ดู",
    "Time for a break?" to "พักสักหน่อยไหม",
    "Last 7 days: %s · about %s a day" to "7 วันที่ผ่านมา: %s · เฉลี่ยวันละประมาณ %s",
    "Top channels, last 7 days" to "ช่องที่ดูมากที่สุดใน 7 วัน",
    "Nothing yet. Time counts only while a video is playing." to "ยังไม่มีข้อมูล นับเวลาเฉพาะตอนที่วิดีโอกำลังเล่น",
    "Daily limit" to "จำกัดเวลาต่อวัน",
    "Get one reminder the day you reach it. Nothing is blocked." to "จะเตือนหนึ่งครั้งเมื่อครบเวลา ไม่มีการบล็อกอะไร",
    "Today: %s" to "วันนี้: %s",
    "YouTube is limiting caption requests right now. Try again in a few minutes." to
        "ตอนนี้ YouTube จำกัดการขอคำบรรยาย ลองใหม่อีกครั้งในอีกไม่กี่นาที",
    "Settings, history, searches, blocked and hidden items, channel groups and watch time" to "การตั้งค่า ประวัติ การค้นหา รายการที่บล็อกและซ่อน กลุ่มช่อง และเวลาที่ดู",
    // Channel tabs, playlists and mixes
    "Shorts" to "Shorts",
    "Releases" to "ผลงานเพลง",
    "Posts" to "โพสต์",
    "Nothing here yet" to "ยังไม่มีอะไรที่นี่",
    "Couldn't load this tab" to "โหลดแท็บนี้ไม่ได้",
    "Mix" to "มิกซ์",
    "Mix - %s" to "มิกซ์ - %s",
    "%s and more" to "%s และอื่นๆ",
    "Start mix" to "เริ่มมิกซ์",
    "YouTube has no mix for this video" to "YouTube ไม่มีมิกซ์สำหรับวิดีโอนี้",
    "Next: %s" to "ถัดไป: %s",
    "Loop playlist" to "เล่นเพลย์ลิสต์ซ้ำ",
    "Leave playlist" to "ออกจากเพลย์ลิสต์",
)
