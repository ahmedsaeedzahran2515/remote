package app.matrixremote.ir

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** أزرار شاشة الريموت. الأسماء المحفوظة مطابقة لمفاتيح matrix_ir_codes.json. */
@Serializable
enum class Button(val key: String) {
    @SerialName("POWER") POWER("POWER"),
    @SerialName("MUTE") MUTE("MUTE"),
    @SerialName("0") N0("0"),
    @SerialName("1") N1("1"),
    @SerialName("2") N2("2"),
    @SerialName("3") N3("3"),
    @SerialName("4") N4("4"),
    @SerialName("5") N5("5"),
    @SerialName("6") N6("6"),
    @SerialName("7") N7("7"),
    @SerialName("8") N8("8"),
    @SerialName("9") N9("9"),
    @SerialName("OK") OK("OK"),
    @SerialName("UP") UP("UP"),
    @SerialName("DOWN") DOWN("DOWN"),
    @SerialName("LEFT") LEFT("LEFT"),
    @SerialName("RIGHT") RIGHT("RIGHT"),
    @SerialName("MENU") MENU("MENU"),
    @SerialName("EXIT") EXIT("EXIT"),
    @SerialName("BACK") BACK("BACK"),
    @SerialName("CH_UP") CH_UP("CH_UP"),
    @SerialName("CH_DOWN") CH_DOWN("CH_DOWN"),
    @SerialName("VOL_UP") VOL_UP("VOL_UP"),
    @SerialName("VOL_DOWN") VOL_DOWN("VOL_DOWN"),
    @SerialName("INFO") INFO("INFO"),
    @SerialName("EPG") EPG("EPG"),
    @SerialName("TV_RADIO") TV_RADIO("TV_RADIO"),
    @SerialName("FAV") FAV("FAV"),
    @SerialName("RED") RED("RED"),
    @SerialName("GREEN") GREEN("GREEN"),
    @SerialName("YELLOW") YELLOW("YELLOW"),
    @SerialName("BLUE") BLUE("BLUE"),
    @SerialName("PLAY") PLAY("PLAY"),
    @SerialName("PAUSE") PAUSE("PAUSE"),
    @SerialName("STOP") STOP("STOP"),
    @SerialName("REWIND") REWIND("REWIND"),
    @SerialName("FORWARD") FORWARD("FORWARD"),
    @SerialName("RECORD") RECORD("RECORD"),
    @SerialName("USB") USB("USB"),
    @SerialName("SOURCE") SOURCE("SOURCE"),
    @SerialName("HOME") HOME("HOME"),
    ;

    val repeats: Boolean
        get() = this in setOf(UP, DOWN, LEFT, RIGHT, CH_UP, CH_DOWN, VOL_UP, VOL_DOWN)

    companion object {
        private val byKey = entries.associateBy { it.key }
        val digits = listOf(N0, N1, N2, N3, N4, N5, N6, N7, N8, N9)

        /** أزرار اختبار آمنة بترتيب الأفضلية: أثرها يظهر على الشاشة ولا تغلق الجهاز. */
        val scanTestOrder = listOf(MENU, INFO, EPG) + digits

        /** لأجهزة غير الريسيفر: أزرار لها أثر واضح ولا تغلق الجهاز. */
        val deviceTestOrder = listOf(MUTE, VOL_UP, SOURCE, MENU, INFO, HOME, EPG) + digits + listOf(VOL_DOWN, UP, OK)

        fun fromKey(key: String): Button? = byKey[key]

        private val aliases: Map<String, Button> = buildMap {
            fun put(b: Button, vararg names: String) = names.forEach { put(it, b) }
            for (b in Button.entries) put(b.key.replace("_", ""), b)
            digits.forEachIndexed { i, b -> put(b, "NUM$i", "NUMERIC$i", "DIGIT$i") }
            put(POWER, "PWR", "POWERONOFF", "ONOFF", "STANDBY", "POWERTOGGLE", "ONSTANDBY")
            put(MUTE, "MUTING")
            put(OK, "ENTER", "SELECT", "CENTER")
            put(UP, "CURSORUP", "ARROWUP", "DPADUP")
            put(DOWN, "CURSORDOWN", "ARROWDOWN", "DPADDOWN")
            put(LEFT, "CURSORLEFT", "ARROWLEFT", "DPADLEFT")
            put(RIGHT, "CURSORRIGHT", "ARROWRIGHT", "DPADRIGHT")
            put(MENU, "MAINMENU")
            put(BACK, "RETURN")
            put(CH_UP, "CHNEXT", "CHUP", "CH+", "CHANNEL+", "CHANNELUP", "PROG+", "PROGUP", "P+", "PR+")
            put(CH_DOWN, "CH-", "CHANNEL-", "CHANNELDOWN", "CHPREV", "CHDN", "PROG-", "PROGDOWN", "P-", "PR-")
            put(VOL_UP, "VOL+", "VOLUME+", "VOLUMEUP")
            put(VOL_DOWN, "VOL-", "VOLUME-", "VOLUMEDOWN", "VOLDN", "VOLUMEDN")
            put(INFO, "INFORMATION", "I")
            put(EPG, "GUIDE")
            put(TV_RADIO, "TVR", "TVRAD")
            put(FAV, "FAVORITE", "FAVORITES", "FAVOURITE", "FAVOURITES")
            put(RED, "R")
            put(GREEN, "G")
            put(YELLOW, "Y")
            put(BLUE, "B")
            put(REWIND, "REW", "FASTREWIND", "FR", "REV", "FASTBACKWARD")
            put(FORWARD, "FF", "FASTFORWARD", "FWD")
            put(RECORD, "REC")
            put(SOURCE, "INPUT", "TVAV", "AVTV", "TVVIDEO", "INPUTSOURCE", "SOURCES")
            put(HOME, "SMARTHUB", "HOMEMENU")
        }

        private fun normalize(label: String): String {
            val up = label.trim().uppercase()
            val base = up.removePrefix("KEY_").removePrefix("BTN_")
            return base.filter { it.isLetterOrDigit() || it == '+' || it == '-' && base.trimEnd().endsWith("-") }
        }

        /** الاسم الواضح فقط. أي اسم غير معروف يرجع null ولا يُخمَّن. */
        fun fromLabel(label: String): Button? = aliases[normalize(label)]

        /** أوسع من POWER نفسه عمدًا، لأن المطلوب ألا نرسل أي كود يغلق الجهاز. */
        fun looksLikePower(label: String): Boolean {
            val n = normalize(label)
            return "POWER" in n || "STANDBY" in n || "PWR" in n || n in setOf("ONOFF", "OFF", "ON", "SHUTDOWN")
        }
    }
}
