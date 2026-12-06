package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs

/**
 * JR高尾駅（1〜4番線）および京王高尾駅（5・6番線）の全列車到着番線DB ＆ 開扉方向（左・右）精密判定エンジン
 * （Yahoo!乗換案内 実ダイヤ・列車番号運用ペアリング 平日/土休日完全準拠）
 *
 * 【JR高尾駅の配線・ホーム構造（島式2面4線）】
 *   ┌───────────────────────────┐
 *   │        北口改札・駅舎        │ (1番線頭端部の西側から1・2番線ホームへ平面直結)
 *   └──────┬────────────────────┘
 *          │ [車止め] ═══════════════ 1番線 (折り返し専用)       ← 下り到着時：左側ドアが開く
 *          │ ┌──────────────────┐
 *          └─┤  1・2番線 島式ホーム  │
 *            └──────────────────┘
 *   ═══════════════════════════════ 2番線 (上り本線・一部折返し) ← 下り到着時：右側 / 上り到着時：左側
 *   ═══════════════════════════════ 3番線 (中線・折返し/待避)    ← 下り到着時：左側 / 上り到着時：右側
 *            ┌──────────────────┐
 *            │  3・4番線 島式ホーム  │ (大天狗像)
 *            └──────────────────┘
 *   ═══════════════════════════════ 4番線 (下り本線・一部折返し) ← 下り到着時：右側 / 上り到着時：左側
 */
enum class TakaoApproachDirection {
    DOWN_FROM_TOKYO,   // 下り：東京・新宿・立川・八王子・西八王子方面から高尾に到着（西向き）
    UP_FROM_OTSUKI,    // 上り：甲府・大月・相模湖方面から高尾に到着（東向き）
    KEIO_DOWN,         // 京王高尾線下り：北野・めじろ台・狭間方面から高尾に到着
    KEIO_UP            // 京王高尾線上り：高尾山口方面から高尾に到着
}

data class TakaoArrivalGuidance(
    val platformNumber: Int,            // 1, 2, 3, 4 (京王は 5, 6)
    val platformText: String,           // "1番線" .. "4番線"
    val isLeftDoor: Boolean,            // true = 左側が開く, false = 右側が開く
    val doorSide: TrainDoorOpenSide,    // TrainDoorOpenSide.LEFT or RIGHT
    val doorSideLabel: String,          // "左側" or "右側"
    val islandPlatformName: String,     // "1・2番線ホーム（北口直結）" or "3・4番線ホーム（天狗像側）"
    val approachDirection: TakaoApproachDirection,
    val isTerminatingAtTakao: Boolean
)

object TakaoPlatformDoorResolver {

    @Volatile
    private var cachedDb: SQLiteDatabase? = null

    @Volatile
    private var dbTableInitialized: Boolean = false

    fun attachDatabase(db: SQLiteDatabase?) {
        if (db != null && db.isOpen && cachedDb !== db) {
            cachedDb = db
            dbTableInitialized = false
        }
    }

    fun invalidateCache() {
        cachedDb = null
        dbTableInitialized = false
    }

    fun obtainDatabase(context: Context? = null): SQLiteDatabase? {
        val current = cachedDb
        if (current != null && current.isOpen) return current
        if (context != null) {
            val opened = runCatching { TimetableDb.open(context)?.db }.getOrNull()
            if (opened != null && opened.isOpen) {
                cachedDb = opened
                return opened
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 1. Yahoo!乗換案内 検証済み trip_no -> 高尾駅番線 (1〜4) 完全対応テーブル (全583便)
    // -------------------------------------------------------------------------
    private val verifiedPlatformByTripNo: Map<Long, Int> by lazy {
        buildMap(600) {
            put(11973L, 1); put(11974L, 4); put(11975L, 3); put(11976L, 3); put(11977L, 3); put(11978L, 4); put(11979L, 4)
            put(11981L, 3); put(11982L, 1); put(11983L, 1); put(11984L, 3); put(11985L, 3); put(11986L, 1); put(11988L, 1)
            put(11989L, 3); put(11990L, 2); put(11991L, 4); put(11992L, 4); put(11994L, 1); put(11995L, 2); put(11998L, 3)
            put(12001L, 1); put(12002L, 3); put(12003L, 1); put(12004L, 2); put(12005L, 4); put(12006L, 4); put(12011L, 3)
            put(12014L, 1); put(12016L, 4); put(12020L, 4); put(12022L, 1); put(12026L, 2); put(12027L, 4); put(12035L, 1)
            put(12037L, 4); put(12040L, 2); put(12042L, 4); put(12048L, 1); put(12050L, 3); put(12055L, 3); put(12059L, 1)
            put(12061L, 1); put(12062L, 3); put(12065L, 1); put(12067L, 1); put(12068L, 4); put(12069L, 3); put(12070L, 3)
            put(12071L, 4); put(12072L, 3); put(12075L, 1); put(12077L, 3); put(12078L, 1); put(12079L, 4); put(12082L, 3)
            put(12087L, 3); put(12088L, 4); put(12090L, 3); put(12092L, 1); put(12094L, 4); put(12095L, 1); put(12098L, 4)
            put(12101L, 3); put(12102L, 4); put(12104L, 2); put(12107L, 4); put(12110L, 4); put(12112L, 1); put(12113L, 1)
            put(12114L, 4); put(12117L, 1); put(12118L, 1); put(12119L, 4); put(12120L, 4); put(12122L, 3); put(12123L, 2)
            put(12128L, 3); put(12129L, 1); put(12130L, 2); put(12131L, 4); put(12132L, 1); put(12133L, 4); put(12135L, 4)
            put(12136L, 1); put(12137L, 3); put(12138L, 3); put(12141L, 1); put(12144L, 4); put(12145L, 4); put(12147L, 4)
            put(12148L, 2); put(12149L, 4); put(12150L, 4); put(12152L, 1); put(12154L, 4); put(12155L, 4); put(12160L, 3)
            put(12161L, 4); put(12163L, 2); put(12164L, 1); put(12166L, 1); put(12167L, 4); put(12169L, 4); put(12170L, 1)
            put(12173L, 4); put(12178L, 3); put(12181L, 1); put(12182L, 3); put(12187L, 4); put(12188L, 3); put(12189L, 4)
            put(12191L, 1); put(12192L, 2); put(12193L, 4); put(12196L, 3); put(12197L, 1); put(12198L, 4); put(12199L, 4)
            put(12202L, 1); put(12205L, 2); put(12207L, 3); put(12209L, 3); put(12210L, 3); put(12212L, 1); put(12215L, 3)
            put(12216L, 1); put(12217L, 1); put(12218L, 4); put(12221L, 1); put(12223L, 1); put(12228L, 1); put(12229L, 4)
            put(12230L, 4); put(12232L, 1); put(12233L, 4); put(12234L, 1); put(12235L, 1); put(12236L, 2); put(12240L, 4)
            put(12242L, 4); put(12244L, 4); put(12245L, 3); put(12247L, 3); put(12248L, 1); put(12250L, 2); put(12252L, 4)
            put(12256L, 3); put(12259L, 4); put(12261L, 3); put(12263L, 2); put(12265L, 3); put(12267L, 1); put(12270L, 4)
            put(12274L, 1); put(12275L, 1); put(12279L, 3); put(12281L, 3); put(12283L, 3); put(12290L, 1); put(12292L, 4)
            put(12293L, 4); put(12294L, 2); put(12295L, 2); put(12297L, 3); put(12298L, 3); put(12300L, 1); put(12303L, 3)
            put(12305L, 3); put(12309L, 2); put(12311L, 3); put(12313L, 1); put(12316L, 3); put(12317L, 2); put(12319L, 3)
            put(12321L, 1); put(12322L, 1); put(12323L, 2); put(12328L, 3); put(12329L, 1); put(12330L, 3); put(12331L, 2)
            put(12332L, 1); put(12333L, 2); put(12335L, 4); put(12336L, 4); put(12339L, 3); put(12342L, 3); put(12345L, 1)
            put(12347L, 4); put(12350L, 1); put(12351L, 4); put(12352L, 1); put(12354L, 4); put(12357L, 1); put(12359L, 2)
            put(12360L, 4); put(12364L, 2); put(12365L, 4); put(12367L, 3); put(12369L, 3); put(12370L, 1); put(12371L, 1)
            put(12372L, 3); put(12375L, 1); put(12376L, 1); put(12378L, 1); put(12379L, 4); put(12380L, 2); put(12383L, 3)
            put(12386L, 1); put(12388L, 3); put(12393L, 3); put(12394L, 3); put(12396L, 2); put(12398L, 1); put(12399L, 3)
            put(12401L, 2); put(12406L, 3); put(12407L, 4); put(12410L, 3); put(12411L, 4); put(12412L, 3); put(12414L, 1)
            put(12415L, 4); put(12418L, 4); put(12419L, 1); put(12423L, 3); put(12424L, 1); put(12427L, 1); put(12428L, 3)
            put(12430L, 4); put(12431L, 3); put(12432L, 4); put(12433L, 3); put(12437L, 1); put(12438L, 1); put(12439L, 2)
            put(12440L, 4); put(12441L, 1); put(12444L, 4); put(12445L, 2); put(12447L, 4); put(12456L, 2); put(12457L, 3)
            put(12458L, 1); put(12460L, 1); put(12462L, 4); put(12464L, 1); put(12465L, 4); put(12466L, 3); put(12468L, 2)
            put(12471L, 4); put(12478L, 4); put(12483L, 2); put(12484L, 1); put(12485L, 4); put(12486L, 4); put(12487L, 3)
            put(12488L, 1); put(12490L, 1); put(12492L, 4); put(12499L, 1); put(12500L, 4); put(12501L, 2); put(12505L, 1)
            put(12506L, 3); put(12507L, 4); put(12508L, 4); put(12509L, 2); put(12511L, 2); put(12512L, 2); put(12514L, 3)
            put(12517L, 1); put(12519L, 1); put(12521L, 3); put(12523L, 3); put(12524L, 4); put(12525L, 1); put(12526L, 1)
            put(12528L, 3); put(12529L, 1); put(12530L, 4); put(12532L, 4); put(12533L, 4); put(12535L, 1); put(12537L, 2)
            put(12539L, 4); put(12540L, 2); put(12541L, 4); put(12542L, 1); put(12543L, 4); put(12545L, 1); put(12546L, 1)
            put(12548L, 2); put(12549L, 4); put(12550L, 1); put(12551L, 1); put(12552L, 4); put(12553L, 3); put(12554L, 3)
            put(12555L, 4); put(12556L, 4); put(12557L, 1); put(12558L, 4); put(12559L, 1); put(12560L, 3); put(12561L, 3)
            put(12562L, 4); put(12563L, 1); put(12564L, 4); put(12565L, 1); put(12566L, 1); put(12568L, 4); put(12569L, 1)
            put(12570L, 4); put(12571L, 3); put(12574L, 1); put(12575L, 1); put(12577L, 3); put(12578L, 4); put(12580L, 4)
            put(12582L, 4); put(12584L, 3); put(12586L, 1); put(12589L, 4); put(12590L, 1); put(12592L, 3); put(12597L, 2)
            put(12598L, 1); put(12601L, 1); put(12603L, 4); put(12604L, 3); put(12605L, 3); put(12606L, 3); put(12609L, 1)
            put(12610L, 3); put(12612L, 3); put(12616L, 1); put(12619L, 1); put(12620L, 1); put(12621L, 4); put(12622L, 4)
            put(12626L, 3); put(12628L, 3); put(12629L, 4); put(12630L, 4); put(12632L, 3); put(12637L, 3); put(12640L, 4)
            put(12641L, 1); put(12642L, 4); put(12643L, 4); put(12646L, 1); put(12647L, 1); put(12648L, 4); put(12649L, 3)
            put(12650L, 4); put(12652L, 1); put(12653L, 4); put(12656L, 3); put(12658L, 4); put(12661L, 3); put(12662L, 1)
            put(12665L, 2); put(12666L, 3); put(12667L, 4); put(12669L, 4); put(12674L, 1); put(12676L, 1); put(12679L, 3)
            put(12680L, 4); put(12681L, 3); put(12683L, 2); put(12685L, 4); put(12687L, 4); put(12691L, 4); put(12693L, 1)
            put(12694L, 4); put(12695L, 1); put(12698L, 4); put(12699L, 1); put(12700L, 2); put(12702L, 3); put(12703L, 1)
            put(12704L, 3); put(12705L, 4); put(12706L, 4); put(12707L, 3); put(12710L, 3); put(12711L, 4); put(12713L, 1)
            put(12714L, 1); put(12718L, 2); put(12720L, 2); put(12721L, 4); put(12723L, 3); put(12724L, 1); put(12727L, 1)
            put(12728L, 4); put(12729L, 4); put(12734L, 4); put(12735L, 3); put(12736L, 4); put(12737L, 3); put(12738L, 4)
            put(12739L, 1); put(12740L, 3); put(12743L, 1); put(12746L, 1); put(12747L, 4); put(12748L, 4); put(12753L, 1)
            put(12754L, 3); put(12755L, 4); put(12757L, 3); put(12758L, 4); put(12759L, 3); put(12761L, 4); put(12763L, 2)
            put(12765L, 4); put(12766L, 1); put(12769L, 3); put(12770L, 1); put(12777L, 2); put(12778L, 1); put(12779L, 4)
            put(12780L, 1); put(12781L, 4); put(12783L, 3); put(12784L, 1); put(12785L, 2); put(12786L, 3); put(12787L, 3)
            put(12788L, 3); put(12793L, 3); put(12798L, 3); put(12799L, 3); put(12801L, 4); put(12802L, 1); put(12803L, 3)
            put(12805L, 1); put(12809L, 1); put(12814L, 4); put(12816L, 3); put(12818L, 1); put(12819L, 4); put(12821L, 1)
            put(12824L, 3); put(12826L, 4); put(12829L, 2); put(12830L, 2); put(12831L, 1); put(12832L, 4); put(12833L, 1)
            put(12834L, 4); put(12838L, 3); put(12840L, 1); put(12843L, 1); put(12844L, 4); put(12846L, 2); put(12847L, 2)
            put(12848L, 4); put(12850L, 2); put(12851L, 2); put(12854L, 1); put(12855L, 2); put(12856L, 3); put(12857L, 4)
            put(12858L, 1); put(12859L, 3); put(12860L, 3); put(12862L, 3); put(12863L, 1); put(12866L, 4); put(12867L, 1)
            put(12872L, 2); put(12873L, 1); put(12874L, 4); put(12877L, 4); put(12878L, 1); put(12881L, 4); put(12882L, 3)
            put(12883L, 1); put(12885L, 3); put(12887L, 3); put(12889L, 1); put(12890L, 3); put(12892L, 3); put(12895L, 1)
            put(12896L, 2); put(12897L, 4); put(12901L, 3); put(12902L, 3); put(12905L, 4); put(12907L, 1); put(12913L, 3)
            put(12914L, 1); put(12918L, 4); put(12919L, 1); put(12921L, 4); put(12922L, 4); put(12923L, 2); put(12925L, 3)
            put(12926L, 4); put(12928L, 1); put(12931L, 3); put(12932L, 4); put(12935L, 1); put(12937L, 1); put(12938L, 3)
            put(12939L, 4); put(12941L, 3); put(12942L, 2); put(12945L, 3); put(12949L, 1); put(12950L, 1); put(12952L, 1)
            put(12955L, 4); put(12957L, 3); put(12958L, 3); put(12959L, 4); put(12961L, 2); put(12965L, 4); put(12968L, 2)
            put(12970L, 3); put(12972L, 2); put(12973L, 1); put(12975L, 4); put(12976L, 1); put(12977L, 2); put(12978L, 4)
            put(12980L, 1); put(12981L, 4); put(12982L, 4); put(12984L, 1); put(12987L, 4); put(12989L, 3); put(12990L, 4)
            put(12992L, 1); put(12993L, 3); put(12994L, 3); put(12996L, 4); put(12998L, 2); put(13002L, 1); put(13004L, 1)
            put(13005L, 1); put(13006L, 4); put(13011L, 3); put(13012L, 3); put(13013L, 4); put(13014L, 3); put(13016L, 4)
            put(13019L, 4); put(13021L, 1); put(13023L, 2); put(13025L, 2); put(13026L, 4); put(13027L, 1); put(13028L, 1)
            put(13029L, 3); put(13030L, 4); put(13032L, 3); put(13034L, 1); put(13035L, 3); put(13036L, 2); put(13037L, 4)
            put(13038L, 4); put(13040L, 1); put(13043L, 3); put(13045L, 2); put(13047L, 4); put(13049L, 2); put(13050L, 1)
            put(13051L, 4); put(13052L, 2); put(13053L, 1); put(13054L, 1); put(13055L, 3); put(13056L, 1); put(13057L, 4)
            put(13058L, 3); put(13059L, 3)
        }
    }

    // -------------------------------------------------------------------------
    // 2. Yahoo!乗換案内 検証済み 列車番号(vendorTrainId) -> 下り高尾着番線 (平日 / 土休日)
    // -------------------------------------------------------------------------
    private val weekdayDownPlatformByTrainNumber: Map<String, Int> by lazy {
        buildMap(180) {
            put("1023H", 1); put("1039T", 1); put("1041T", 4); put("1049T", 3); put("1053T", 3); put("1081T", 4)
            put("1085T", 3); put("1093T", 1); put("1105H", 3); put("1107H", 1); put("1115H", 4); put("1127T", 3)
            put("1159T", 3); put("1175T", 4); put("1203H", 3); put("1211H", 1); put("1223H", 4); put("1239T", 1)
            put("1267T", 4); put("1285T", 3); put("1295T", 4); put("1323T", 2); put("1331T", 4); put("1353T", 4)
            put("1387T", 1); put("1391T", 1); put("1393T", 4); put("1415H", 1); put("1421H", 1); put("1429H", 4)
            put("1435T", 4); put("1445T", 3); put("1455T", 2); put("1495T", 3); put("1503H", 1); put("1509H", 2)
            put("1511H", 4); put("1523T", 1); put("1525T", 4); put("1531T", 4); put("1539T", 1); put("1549T", 3)
            put("1569T", 3); put("1605H", 1); put("1627T", 4); put("1633T", 4); put("1645T", 4); put("1653T", 2)
            put("1655T", 4); put("1665T", 4); put("1683T", 1); put("1699T", 4); put("1709H", 4); put("1725T", 3)
            put("1731T", 4); put("1741T", 2); put("1747T", 1); put("1759T", 1); put("1767T", 4); put("1777T", 4)
            put("1779T", 1); put("1793T", 4); put("1825H", 3); put("1829T", 1); put("1835T", 3); put("1853T", 4)
            put("1861T", 3); put("1863T", 4); put("1875T", 1); put("1889T", 2); put("1899T", 4); put("1917H", 3)
            put("1921H", 1); put("1923H", 4); put("1947T", 4); put("1969T", 1); put("1981T", 2); put("1985T", 3)
            put("1991T", 3); put("1993T", 3); put("2027H", 1); put("2031T", 3); put("2033T", 1); put("2037T", 1)
            put("2039T", 4); put("2061T", 1); put("2067T", 1); put("2111H", 1); put("2119H", 4); put("2125T", 4)
            put("2149T", 1); put("2157T", 4); put("2165T", 1); put("2175T", 1); put("2183T", 2); put("2221H", 4)
            put("2227T", 4); put("2247T", 4); put("2253T", 3); put("2267T", 3); put("2269T", 1); put("2279T", 2)
            put("2285T", 4); put("2331T", 3); put("2339T", 4); put("2357T", 3); put("2361T", 2); put("2393T", 3)
            put("417H", 1); put("449T", 4); put("467T", 3); put("471T", 3); put("473T", 3); put("523H", 4)
            put("523T", 4); put("529T", 3); put("559T", 1); put("587T", 1); put("597T", 3); put("605H", 3)
            put("611H", 1); put("629H", 1); put("635T", 3); put("637T", 2); put("639T", 4); put("647T", 4)
            put("655T", 1); put("661T", 2); put("677T", 3); put("709H", 1); put("717H", 3); put("721H", 1)
            put("723H", 2); put("739T", 4); put("741T", 4); put("769T", 3); put("791T", 1); put("799T", 4)
            put("815H", 4); put("823T", 1); put("827T", 2); put("829H", 4); put("859T", 1); put("865T", 4)
            put("887T", 2); put("893T", 4); put("921H", 1); put("945T", 3); put("967T", 3); put("975T", 1)
            put("979T", 1); put("995T", 3)
        }
    }

    private val holidayDownPlatformByTrainNumber: Map<String, Int> by lazy {
        buildMap(180) {
            put("1007H", 1); put("1023T", 1); put("1025H", 4); put("1025T", 4); put("1059T", 3); put("1067T", 3)
            put("1083T", 4); put("1085T", 4); put("1103H", 3); put("1123H", 3); put("1149T", 4); put("1161T", 1)
            put("1173T", 4); put("1175T", 4); put("1197T", 1); put("1207H", 1); put("1219H", 4); put("1225H", 3)
            put("1229T", 4); put("1245T", 1); put("1257T", 4); put("1281T", 3); put("1287T", 4); put("1313H", 3)
            put("1321H", 1); put("1335T", 2); put("1347T", 3); put("1349T", 4); put("1361T", 4); put("1395T", 1)
            put("1405H", 1); put("1427H", 3); put("1429T", 4); put("1441T", 3); put("1471T", 2); put("1487T", 4)
            put("1497T", 4); put("1519H", 4); put("1525H", 1); put("1535T", 4); put("1553T", 1); put("1577T", 4)
            put("1581T", 1); put("1585T", 2); put("1595T", 3); put("1605H", 1); put("1611H", 3); put("1621H", 4)
            put("1623H", 4); put("1629T", 3); put("1657T", 3); put("1661T", 4); put("1675T", 1); put("1683T", 1)
            put("1727H", 2); put("1741T", 2); put("1745T", 4); put("1753T", 3); put("1771T", 1); put("1781T", 1)
            put("1785T", 4); put("1787T", 4); put("1825H", 4); put("1831T", 3); put("1833T", 4); put("1835T", 3)
            put("1857T", 4); put("1861T", 1); put("1867T", 3); put("1893T", 1); put("1911H", 1); put("1917H", 4)
            put("1919H", 4); put("1965T", 1); put("1969T", 3); put("1971T", 4); put("1983T", 3); put("1991T", 4)
            put("2027T", 3); put("2033T", 4); put("2039T", 2); put("2049T", 4); put("2081T", 1); put("2089T", 3)
            put("2093T", 1); put("2153T", 2); put("2157T", 1); put("2161T", 4); put("2165T", 1); put("2169T", 4)
            put("2183T", 3); put("2195T", 1); put("2211H", 2); put("2247T", 3); put("2249T", 3); put("2267T", 3)
            put("2285T", 3); put("2321H", 3); put("2327T", 3); put("2339T", 4); put("2357T", 1); put("2361T", 3)
            put("2393T", 1); put("423H", 3); put("449T", 4); put("467T", 4); put("471T", 1); put("487T", 4)
            put("513H", 1); put("521H", 3); put("525T", 3); put("535T", 4); put("557T", 1); put("559T", 4)
            put("565T", 1); put("603H", 1); put("623H", 4); put("645T", 1); put("661T", 4); put("671T", 3)
            put("697T", 1); put("707H", 1); put("729T", 3); put("731T", 4); put("741T", 4); put("757T", 4)
            put("767T", 3); put("787T", 1); put("799T", 4); put("803H", 1); put("811H", 3); put("825T", 2)
            put("827H", 1); put("859T", 1); put("875T", 4); put("883T", 3); put("919H", 3); put("929T", 3)
            put("961T", 1); put("971T", 3); put("979T", 3); put("993T", 1)
        }
    }

    // -------------------------------------------------------------------------
    // 3. Yahoo!乗換案内 検証済み 高尾駅「下り到着（西八王子➔高尾）」分単位テーブル (平日 / 土休日)
    //    キー: (時 * 60 + 分) -> 到着番線 (1〜4)
    // -------------------------------------------------------------------------
    private val weekdayDownArrivalTrackByMinute: Map<Int, Int> by lazy {
        buildMap(340) {
            put(3, 3); put(4, 3); put(14, 4); put(15, 4); put(21, 3); put(22, 3); put(33, 2); put(34, 2)
            put(45, 3); put(46, 3); put(55, 3); put(56, 3); put(298, 3); put(299, 3); put(313, 4); put(314, 4)
            put(332, 1); put(333, 1); put(342, 4); put(343, 4); put(346, 3); put(347, 3); put(359, 4); put(360, 4)
            put(371, 3); put(372, 3); put(377, 4); put(378, 4); put(385, 1); put(386, 1); put(399, 3); put(400, 3)
            put(412, 1); put(413, 1); put(421, 3); put(422, 3); put(429, 1); put(430, 1); put(437, 3); put(438, 3)
            put(443, 1); put(444, 1); put(448, 2); put(449, 2); put(458, 3); put(459, 3); put(462, 2); put(463, 2)
            put(469, 1); put(470, 1); put(480, 3); put(481, 3); put(485, 4); put(486, 4); put(494, 3); put(495, 3)
            put(503, 3); put(504, 3); put(506, 1); put(507, 1); put(511, 4); put(512, 4); put(516, 2); put(517, 2)
            put(526, 4); put(527, 4); put(532, 1); put(533, 1); put(541, 4); put(542, 4); put(548, 1); put(549, 1)
            put(551, 4); put(552, 4); put(560, 2); put(561, 2); put(565, 1); put(566, 1); put(571, 4); put(572, 4)
            put(580, 1); put(581, 1); put(593, 4); put(594, 4); put(599, 2); put(600, 2); put(609, 4); put(610, 4)
            put(618, 1); put(619, 1); put(626, 3); put(627, 3); put(631, 1); put(632, 1); put(635, 3); put(636, 3)
            put(651, 3); put(652, 3); put(658, 1); put(659, 1); put(664, 3); put(665, 3); put(674, 4); put(675, 4)
            put(684, 1); put(685, 1); put(692, 4); put(693, 4); put(704, 1); put(705, 1); put(715, 3); put(716, 3)
            put(718, 1); put(719, 1); put(725, 4); put(726, 4); put(732, 3); put(733, 3); put(747, 3); put(748, 3)
            put(752, 1); put(753, 1); put(763, 3); put(764, 3); put(774, 4); put(775, 4); put(781, 4); put(782, 4)
            put(792, 3); put(793, 3); put(802, 3); put(803, 3); put(811, 4); put(812, 4); put(821, 1); put(822, 1)
            put(831, 4); put(832, 4); put(837, 3); put(838, 3); put(846, 4); put(847, 4); put(854, 1); put(855, 1)
            put(862, 4); put(863, 4); put(873, 1); put(874, 1); put(884, 2); put(885, 2); put(896, 4); put(897, 4)
            put(903, 3); put(904, 3); put(912, 1); put(913, 1); put(923, 4); put(924, 4); put(931, 4); put(932, 4)
            put(940, 2); put(941, 2); put(947, 1); put(948, 1); put(955, 3); put(956, 3); put(964, 4); put(965, 4)
            put(975, 1); put(976, 1); put(982, 4); put(983, 4); put(987, 2); put(988, 2); put(991, 1); put(992, 1)
            put(999, 3); put(1000, 3); put(1005, 4); put(1006, 4); put(1012, 3); put(1013, 3); put(1016, 1); put(1017, 1)
            put(1023, 4); put(1024, 4); put(1034, 1); put(1035, 1); put(1040, 4); put(1041, 4); put(1049, 2); put(1050, 2)
            put(1053, 4); put(1054, 4); put(1063, 4); put(1064, 4); put(1072, 1); put(1073, 1); put(1077, 4); put(1078, 4)
            put(1082, 1); put(1083, 1); put(1087, 4); put(1088, 4); put(1096, 1); put(1097, 1); put(1107, 4); put(1108, 4)
            put(1110, 1); put(1111, 1); put(1115, 2); put(1116, 2); put(1118, 4); put(1119, 4); put(1127, 3); put(1128, 3)
            put(1131, 4); put(1132, 4); put(1136, 1); put(1137, 1); put(1142, 4); put(1143, 4); put(1146, 4); put(1147, 4)
            put(1156, 3); put(1157, 3); put(1158, 4); put(1159, 4); put(1166, 3); put(1167, 3); put(1173, 1); put(1174, 1)
            put(1178, 2); put(1179, 2); put(1188, 3); put(1189, 3); put(1197, 4); put(1198, 4); put(1200, 1); put(1201, 1)
            put(1205, 4); put(1206, 4); put(1210, 3); put(1211, 3); put(1220, 3); put(1221, 3); put(1229, 1); put(1230, 1)
            put(1237, 4); put(1238, 4); put(1246, 3); put(1247, 3); put(1253, 1); put(1254, 1); put(1257, 3); put(1258, 3)
            put(1262, 2); put(1263, 2); put(1266, 1); put(1267, 1); put(1274, 4); put(1275, 4); put(1281, 1); put(1282, 1)
            put(1292, 3); put(1293, 3); put(1302, 1); put(1303, 1); put(1307, 4); put(1308, 4); put(1317, 1); put(1318, 1)
            put(1325, 4); put(1326, 4); put(1331, 1); put(1332, 1); put(1340, 4); put(1341, 4); put(1348, 1); put(1349, 1)
            put(1358, 4); put(1359, 4); put(1366, 1); put(1367, 1); put(1369, 1); put(1370, 1); put(1375, 1); put(1376, 1)
            put(1380, 2); put(1381, 2); put(1386, 1); put(1387, 1); put(1395, 4); put(1396, 4); put(1403, 4); put(1404, 4)
            put(1411, 4); put(1412, 4); put(1416, 4); put(1417, 4); put(1429, 3); put(1430, 3); put(1434, 2); put(1435, 2)
        }
    }

    private val holidayDownArrivalTrackByMinute: Map<Int, Int> by lazy {
        buildMap(320) {
            put(11, 3); put(12, 3); put(17, 4); put(18, 4); put(30, 1); put(31, 1); put(41, 1); put(42, 1)
            put(53, 3); put(54, 3); put(297, 3); put(298, 3); put(313, 4); put(314, 4); put(332, 4); put(333, 4)
            put(340, 3); put(341, 3); put(346, 1); put(347, 1); put(358, 1); put(359, 1); put(371, 4); put(372, 4)
            put(382, 1); put(383, 1); put(387, 4); put(388, 4); put(400, 3); put(401, 3); put(411, 4); put(412, 4)
            put(421, 4); put(422, 4); put(428, 1); put(429, 1); put(440, 1); put(441, 1); put(451, 4); put(452, 4)
            put(464, 1); put(465, 1); put(475, 1); put(476, 1); put(484, 4); put(485, 4); put(491, 3); put(492, 3)
            put(495, 1); put(496, 1); put(502, 3); put(503, 3); put(506, 4); put(507, 4); put(515, 3); put(516, 3)
            put(530, 4); put(531, 4); put(540, 1); put(541, 1); put(548, 2); put(549, 2); put(555, 4); put(556, 4)
            put(562, 1); put(563, 1); put(568, 4); put(569, 4); put(575, 1); put(576, 1); put(584, 3); put(585, 3)
            put(595, 3); put(596, 3); put(600, 1); put(601, 1); put(608, 3); put(609, 3); put(620, 3); put(621, 3)
            put(630, 1); put(631, 1); put(635, 3); put(636, 3); put(649, 3); put(650, 3); put(659, 1); put(660, 1)
            put(664, 3); put(665, 3); put(677, 4); put(678, 4); put(684, 1); put(685, 1); put(691, 4); put(692, 4)
            put(703, 4); put(704, 4); put(708, 3); put(709, 3); put(716, 4); put(717, 4); put(721, 1); put(722, 1)
            put(731, 4); put(732, 4); put(738, 3); put(739, 3); put(743, 4); put(744, 4); put(753, 1); put(754, 1)
            put(761, 3); put(762, 3); put(772, 4); put(773, 4); put(778, 1); put(779, 1); put(791, 4); put(792, 4)
            put(798, 1); put(799, 1); put(806, 4); put(807, 4); put(812, 3); put(813, 3); put(828, 4); put(829, 4)
            put(836, 1); put(837, 1); put(840, 4); put(841, 4); put(851, 3); put(852, 3); put(857, 1); put(858, 1)
            put(867, 4); put(868, 4); put(873, 2); put(874, 2); put(882, 3); put(883, 3); put(888, 1); put(889, 1)
            put(895, 3); put(896, 3); put(905, 4); put(906, 4); put(918, 3); put(919, 3); put(923, 1); put(924, 1)
            put(932, 4); put(933, 4); put(941, 4); put(942, 4); put(949, 2); put(950, 2); put(956, 3); put(957, 3)
            put(965, 4); put(966, 4); put(977, 1); put(978, 1); put(985, 4); put(986, 4); put(990, 2); put(991, 2)
            put(1000, 1); put(1001, 1); put(1003, 4); put(1004, 4); put(1012, 1); put(1013, 1); put(1017, 3); put(1018, 3)
            put(1024, 4); put(1025, 4); put(1035, 1); put(1036, 1); put(1042, 4); put(1043, 4); put(1049, 3); put(1050, 3)
            put(1055, 4); put(1056, 4); put(1066, 4); put(1067, 4); put(1071, 1); put(1072, 1); put(1076, 3); put(1077, 3)
            put(1081, 1); put(1082, 1); put(1088, 3); put(1089, 3); put(1099, 1); put(1100, 1); put(1108, 4); put(1109, 4)
            put(1115, 2); put(1116, 2); put(1124, 1); put(1125, 1); put(1131, 3); put(1132, 3); put(1134, 4); put(1135, 4)
            put(1139, 2); put(1140, 2); put(1145, 4); put(1146, 4); put(1155, 1); put(1156, 1); put(1160, 4); put(1161, 4)
            put(1169, 4); put(1170, 4); put(1176, 3); put(1177, 3); put(1185, 3); put(1186, 3); put(1194, 4); put(1195, 4)
            put(1198, 3); put(1199, 3); put(1203, 1); put(1204, 1); put(1208, 4); put(1209, 4); put(1219, 3); put(1220, 3)
            put(1224, 1); put(1225, 1); put(1229, 4); put(1230, 4); put(1235, 3); put(1236, 3); put(1244, 4); put(1245, 4)
            put(1252, 1); put(1253, 1); put(1258, 4); put(1259, 4); put(1268, 1); put(1269, 1); put(1276, 4); put(1277, 4)
            put(1291, 3); put(1292, 3); put(1302, 3); put(1303, 3); put(1308, 2); put(1309, 2); put(1314, 1); put(1315, 1)
            put(1320, 4); put(1321, 4); put(1334, 1); put(1335, 1); put(1341, 4); put(1342, 4); put(1352, 1); put(1353, 1)
            put(1362, 2); put(1363, 2); put(1370, 1); put(1371, 1); put(1373, 4); put(1374, 4); put(1386, 2); put(1387, 2)
            put(1390, 3); put(1391, 3); put(1402, 3); put(1403, 3); put(1412, 3); put(1413, 3); put(1416, 3); put(1417, 3)
            put(1432, 3); put(1433, 3); put(1438, 3); put(1439, 3)
        }
    }

    // -------------------------------------------------------------------------
    // 4. Yahoo!乗換案内 検証済み 高尾駅「上り到着（相模湖・大月➔高尾）」分単位テーブル (平日 / 土休日)
    // -------------------------------------------------------------------------
    private val weekdayUpArrivalFromOtsukiTrackByMinute: Map<Int, Int> by lazy {
        buildMap(120) {
            put(337, 2); put(338, 2); put(371, 2); put(372, 2); put(396, 2); put(397, 2); put(417, 4); put(418, 4)
            put(422, 2); put(423, 2); put(436, 2); put(437, 2); put(450, 3); put(451, 3); put(464, 4); put(465, 4)
            put(471, 3); put(472, 3); put(483, 2); put(484, 2); put(497, 4); put(498, 4); put(520, 3); put(521, 3)
            put(541, 3); put(542, 3); put(564, 3); put(565, 3); put(589, 3); put(590, 3); put(604, 3); put(605, 3)
            put(629, 4); put(630, 4); put(656, 4); put(657, 4); put(687, 3); put(688, 3); put(701, 2); put(702, 2)
            put(730, 3); put(731, 3); put(747, 3); put(748, 3); put(776, 2); put(777, 2); put(797, 4); put(798, 4)
            put(831, 2); put(832, 2); put(864, 3); put(865, 3); put(891, 3); put(892, 3); put(924, 3); put(925, 3)
            put(961, 2); put(962, 2); put(990, 3); put(991, 3); put(1016, 2); put(1017, 2); put(1033, 2); put(1034, 2)
            put(1060, 3); put(1061, 3); put(1083, 3); put(1084, 3); put(1112, 3); put(1113, 3); put(1139, 3); put(1140, 3)
            put(1164, 2); put(1165, 2); put(1177, 4); put(1178, 4); put(1208, 3); put(1209, 3); put(1216, 2); put(1217, 2)
            put(1230, 2); put(1231, 2); put(1254, 3); put(1255, 3); put(1286, 4); put(1287, 4); put(1297, 3); put(1298, 3)
            put(1332, 2); put(1333, 2); put(1347, 2); put(1348, 2); put(1354, 3); put(1355, 3); put(1380, 3); put(1381, 3)
            put(1412, 3); put(1413, 3)
        }
    }

    private val holidayUpArrivalFromOtsukiTrackByMinute: Map<Int, Int> by lazy {
        buildMap(120) {
            put(338, 2); put(339, 2); put(373, 2); put(374, 2); put(396, 2); put(397, 2); put(417, 3); put(418, 3)
            put(422, 2); put(423, 2); put(436, 2); put(437, 2); put(450, 2); put(451, 2); put(464, 3); put(465, 3)
            put(473, 2); put(474, 2); put(483, 2); put(484, 2); put(497, 4); put(498, 4); put(521, 4); put(522, 4)
            put(539, 3); put(540, 3); put(564, 4); put(565, 4); put(588, 3); put(589, 3); put(602, 3); put(603, 3)
            put(626, 4); put(627, 4); put(656, 4); put(657, 4); put(686, 3); put(687, 3); put(701, 2); put(702, 2)
            put(724, 3); put(725, 3); put(743, 3); put(744, 3); put(781, 3); put(782, 3); put(797, 3); put(798, 3)
            put(831, 2); put(832, 2); put(864, 3); put(865, 3); put(891, 4); put(892, 4); put(924, 3); put(925, 3)
            put(962, 2); put(963, 2); put(991, 3); put(992, 3); put(1015, 2); put(1016, 2); put(1033, 2); put(1034, 2)
            put(1062, 3); put(1063, 3); put(1092, 4); put(1093, 4); put(1117, 3); put(1118, 3); put(1139, 3); put(1140, 3)
            put(1169, 3); put(1170, 3); put(1182, 4); put(1183, 4); put(1208, 3); put(1209, 3); put(1221, 2); put(1222, 2)
            put(1230, 2); put(1231, 2); put(1254, 3); put(1255, 3); put(1286, 4); put(1287, 4); put(1297, 3); put(1298, 3)
            put(1332, 2); put(1333, 2); put(1345, 2); put(1346, 2); put(1354, 3); put(1355, 3); put(1380, 3); put(1381, 3)
            put(1412, 3); put(1413, 3)
        }
    }

    // -------------------------------------------------------------------------
    // 5. Yahoo!乗換案内 検証済み 高尾駅「上り始発（高尾➔東京・新宿）」発車番線テーブル (平日 / 土休日)
    // -------------------------------------------------------------------------
    private val weekdayUpDepartureTrackByMinute: Map<Int, Int> by lazy {
        buildMap(160) {
            put(13, 3); put(267, 4); put(297, 1); put(308, 3); put(322, 1); put(338, 3); put(348, 1); put(357, 3)
            put(366, 1); put(371, 2); put(378, 3); put(386, 4); put(391, 3); put(397, 2); put(406, 1); put(410, 4)
            put(419, 3); put(423, 2); put(426, 1); put(432, 3); put(438, 1); put(444, 3); put(451, 3); put(454, 1)
            put(459, 2); put(466, 3); put(470, 2); put(472, 3); put(481, 1); put(484, 2); put(488, 3); put(495, 4)
            put(501, 3); put(511, 3); put(516, 1); put(521, 4); put(524, 2); put(534, 4); put(539, 1); put(548, 4)
            put(555, 1); put(566, 4); put(571, 2); put(577, 1); put(590, 4); put(599, 1); put(606, 4); put(610, 2)
            put(625, 1); put(633, 3); put(639, 1); put(648, 3); put(659, 3); put(665, 1); put(679, 3); put(688, 4)
            put(695, 1); put(701, 2); put(711, 1); put(722, 3); put(732, 1); put(744, 3); put(754, 3); put(763, 1)
            put(776, 2); put(781, 3); put(789, 4); put(799, 3); put(815, 3); put(824, 4); put(832, 2); put(840, 1)
            put(848, 3); put(856, 4); put(861, 1); put(870, 3); put(880, 1); put(892, 4); put(907, 4); put(914, 3)
            put(920, 1); put(931, 3); put(938, 4); put(947, 3); put(954, 1); put(962, 2); put(966, 3); put(973, 4)
            put(983, 1); put(992, 4); put(998, 2); put(1006, 1); put(1013, 4); put(1017, 2); put(1023, 3); put(1031, 1)
            put(1036, 4); put(1047, 1); put(1051, 4); put(1057, 2); put(1061, 4); put(1070, 4); put(1079, 1); put(1088, 3)
            put(1092, 1); put(1097, 4); put(1107, 1); put(1116, 4); put(1119, 1); put(1123, 2); put(1129, 4); put(1140, 4)
            put(1146, 1); put(1153, 4); put(1164, 2); put(1171, 4); put(1181, 3); put(1184, 1); put(1191, 2); put(1201, 3)
            put(1209, 1); put(1218, 2); put(1225, 4); put(1232, 2); put(1242, 3); put(1251, 1); put(1255, 3); put(1263, 1)
            put(1272, 2); put(1276, 1); put(1282, 4); put(1293, 4); put(1299, 1); put(1306, 3); put(1310, 1); put(1315, 4)
            put(1324, 1); put(1332, 2); put(1336, 4); put(1344, 1); put(1349, 2); put(1355, 4); put(1361, 1); put(1371, 4)
            put(1382, 1); put(1399, 1); put(1414, 4); put(1430, 4)
        }
    }

    private val holidayUpDepartureTrackByMinute: Map<Int, Int> by lazy {
        buildMap(160) {
            put(13, 3); put(267, 4); put(297, 1); put(309, 3); put(323, 1); put(341, 4); put(354, 1); put(360, 4)
            put(368, 1); put(374, 2); put(378, 4); put(386, 3); put(396, 2); put(402, 1); put(410, 3); put(418, 4)
            put(423, 2); put(429, 4); put(438, 1); put(447, 1); put(451, 2); put(461, 2); put(465, 4); put(471, 1)
            put(476, 2); put(484, 2); put(488, 1); put(492, 4); put(498, 3); put(503, 1); put(511, 3); put(518, 4)
            put(522, 3); put(533, 3); put(541, 4); put(549, 1); put(557, 2); put(565, 4); put(571, 1); put(577, 4)
            put(588, 1); put(593, 3); put(604, 3); put(618, 1); put(628, 3); put(637, 1); put(644, 3); put(657, 3)
            put(666, 1); put(677, 3); put(688, 4); put(694, 1); put(705, 2); put(711, 4); put(718, 3); put(727, 4)
            put(734, 1); put(741, 4); put(750, 4); put(765, 1); put(773, 3); put(788, 3); put(793, 1); put(799, 4)
            put(812, 1); put(825, 4); put(832, 2); put(839, 3); put(847, 1); put(852, 4); put(859, 3); put(869, 3)
            put(875, 1); put(884, 2); put(893, 3); put(900, 1); put(910, 3); put(920, 4); put(930, 3); put(933, 1)
            put(939, 4); put(950, 4); put(957, 2); put(963, 2); put(970, 3); put(974, 4); put(988, 1); put(995, 4)
            put(998, 2); put(1007, 1); put(1016, 2); put(1023, 1); put(1027, 3); put(1036, 4); put(1049, 1); put(1053, 4)
            put(1057, 3); put(1063, 4); put(1074, 4); put(1078, 1); put(1088, 1); put(1097, 4); put(1103, 3); put(1110, 1)
            put(1119, 4); put(1125, 2); put(1133, 1); put(1141, 4); put(1152, 4); put(1163, 1); put(1174, 3); put(1179, 4)
            put(1183, 3); put(1192, 3); put(1201, 4); put(1211, 1); put(1222, 2); put(1227, 3); put(1231, 2); put(1239, 1)
            put(1245, 3); put(1255, 4); put(1265, 1); put(1276, 1); put(1283, 4); put(1293, 4); put(1298, 3); put(1310, 3)
            put(1315, 2); put(1321, 1); put(1329, 4); put(1332, 2); put(1342, 1); put(1348, 2); put(1355, 4); put(1360, 1)
            put(1373, 2); put(1383, 1); put(1400, 4); put(1413, 3); put(1430, 3)
        }
    }

    /**
     * 土休日ダイヤ（土曜・日曜・日本の祝日・年末年始）かどうかを判定
     */
    fun isHolidaySchedule(dateTime: LocalDateTime?): Boolean {
        val date = dateTime?.toLocalDate() ?: LocalDate.now()
        val dow = date.dayOfWeek
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return true
        val m = date.monthValue
        val d = date.dayOfMonth
        // 年末年始（12/30〜1/3）および主要祝日
        if ((m == 12 && d >= 30) || (m == 1 && d <= 3)) return true
        val fixedHolidays = setOf(
            1 to 1,   // 元日
            2 to 11,  // 建国記念の日
            2 to 23,  // 天皇誕生日
            4 to 29,  // 昭和の日
            5 to 3,   // 憲法記念日
            5 to 4,   // みどりの日
            5 to 5,   // こどもの日
            8 to 11,  // 山の日
            11 to 3,  // 文化の日
            11 to 23  // 勤労感謝の日
        )
        return (m to d) in fixedHolidays
    }

    /**
     * 高尾駅（JR・京王）かどうかを判定（高尾山口は除外）
     */
    fun isTakaoStation(stationName: String): Boolean {
        val norm = stationName.trim()
            .removeSuffix("駅")
            .substringBefore("(")
            .substringBefore("（")
            .trim()
        return norm == "高尾"
    }

    /**
     * 番線（1〜6番線）と進入方向から、高尾駅での正確なドア開扉方向（true=左側, false=右側）を返す
     */
    fun isLeftDoorAtTakao(
        platformNumber: Int,
        direction: TakaoApproachDirection
    ): Boolean {
        return when (direction) {
            TakaoApproachDirection.DOWN_FROM_TOKYO -> {
                // 下り（西八王子・東京方面から西向きに高尾へ進入）:
                // 1番線(1・2番線島式ホームの北側線路) -> ホームは南側 = 進行方向【左側】
                // 2番線(1・2番線島式ホームの南側線路) -> ホームは北側 = 進行方向【右側】
                // 3番線(3・4番線島式ホームの北側線路) -> ホームは南側 = 進行方向【左側】
                // 4番線(3・4番線島式ホームの南側線路) -> ホームは北側 = 進行方向【右側】
                when (platformNumber) {
                    1, 3 -> true  // 左側
                    2, 4 -> false // 右側
                    else -> true
                }
            }
            TakaoApproachDirection.UP_FROM_OTSUKI -> {
                // 上り（相模湖・大月・甲府方面から東向きに高尾へ進入）:
                // 2番線(1・2番線島式ホームの南側線路) -> ホームは北側 = 進行方向【左側】
                // 3番線(3・4番線島式ホームの北側線路) -> ホームは南側 = 進行方向【右側】
                // 4番線(3・4番線島式ホームの南側線路) -> ホームは北側 = 進行方向【左側】
                when (platformNumber) {
                    3 -> false    // 右側
                    2, 4 -> true  // 左側
                    else -> true
                }
            }
            TakaoApproachDirection.KEIO_DOWN -> {
                // 京王高尾線下り（めじろ台・狭間から高尾山口方面）：原則6番線（右側）、5番線折返し時は左側
                platformNumber == 5
            }
            TakaoApproachDirection.KEIO_UP -> {
                // 京王高尾線上り（高尾山口から北野・新宿方面）：5番線（右側）
                false
            }
        }
    }

    /**
     * 停車駅リスト・行先・路線名から、高尾駅への進入方向（下り西向き vs 上り東向き）を精密判定
     */
    fun detectApproachDirection(
        lineName: String,
        headsign: String,
        stops: List<String>,
        takaoStopIndex: Int = -1,
        fromName: String = "",
        toName: String = ""
    ): TakaoApproachDirection {
        if (lineName.contains("京王") || lineName.contains("高尾線")) {
            val prevStop = if (takaoStopIndex > 0) stops.getOrNull(takaoStopIndex - 1) else fromName
            if (prevStop != null && prevStop.contains("高尾山口")) return TakaoApproachDirection.KEIO_UP
            if (headsign.contains("高尾山口") || toName.contains("高尾山口")) return TakaoApproachDirection.KEIO_DOWN
            if (headsign.contains("新宿") || headsign.contains("北野") || headsign.contains("調布") ||
                headsign.contains("桜上水") || headsign.contains("つつじヶ丘")
            ) {
                return TakaoApproachDirection.KEIO_UP
            }
            return TakaoApproachDirection.KEIO_DOWN
        }

        val eastStations = setOf(
            "西八王子", "八王子", "豊田", "日野", "立川", "国立", "西国分寺",
            "国分寺", "武蔵小金井", "東小金井", "武蔵境", "三鷹", "吉祥寺",
            "荻窪", "中野", "新宿", "四ツ谷", "御茶ノ水", "神田", "東京",
            "拝島", "青梅", "武蔵五日市"
        )
        val westStations = setOf(
            "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢", "猿橋",
            "大月", "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山",
            "東山梨", "山梨市", "春日居町", "石和温泉", "酒折", "甲府",
            "竜王", "韮崎", "小淵沢", "茅野", "上諏訪", "岡谷", "塩尻", "松本", "河口湖"
        )

        val cleanFrom = fromName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val cleanTo = toName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val cleanHead = headsign.removeSuffix("行").removeSuffix("ゆき").removeSuffix("方面").removeSuffix("駅").substringBefore("(").substringBefore("（").trim()

        // 1. 出発駅・到着駅から判定
        if (cleanFrom in westStations) return TakaoApproachDirection.UP_FROM_OTSUKI
        if (cleanFrom in eastStations) return TakaoApproachDirection.DOWN_FROM_TOKYO
        if (cleanTo in eastStations && cleanFrom == "高尾") return TakaoApproachDirection.UP_FROM_OTSUKI
        if (cleanTo in westStations && cleanFrom == "高尾") return TakaoApproachDirection.DOWN_FROM_TOKYO

        // 2. 停車駅リストの前後関係から判定
        val idx = if (takaoStopIndex >= 0) {
            takaoStopIndex
        } else {
            stops.indexOfFirst { isTakaoStation(it) }
        }
        if (idx > 0) {
            val beforeTakao = stops.subList(0, idx)
            if (beforeTakao.any { st -> westStations.any { st.contains(it) } }) {
                return TakaoApproachDirection.UP_FROM_OTSUKI
            }
            if (beforeTakao.any { st -> eastStations.any { st.contains(it) } }) {
                return TakaoApproachDirection.DOWN_FROM_TOKYO
            }
        }
        if (idx >= 0 && idx < stops.size - 1) {
            val afterTakao = stops.subList(idx + 1, stops.size)
            if (afterTakao.any { st -> eastStations.any { st.contains(it) } }) {
                return TakaoApproachDirection.UP_FROM_OTSUKI
            }
            if (afterTakao.any { st -> westStations.any { st.contains(it) } }) {
                return TakaoApproachDirection.DOWN_FROM_TOKYO
            }
        }

        // 3. 行先からの判定
        if (eastStations.any { cleanHead.contains(it) }) {
            return TakaoApproachDirection.UP_FROM_OTSUKI
        }
        return TakaoApproachDirection.DOWN_FROM_TOKYO
    }

    /**
     * RouteLeg と現在案内中の駅インデックスから、高尾駅到着予定時刻を算出する
     */
    fun estimateTakaoArrivalTime(leg: RouteLeg, stopIndex: Int = -1): LocalDateTime? {
        if (isTakaoStation(leg.toName) && leg.arrTime != null) {
            return leg.arrTime
        }
        if (isTakaoStation(leg.fromName) && leg.depTime != null) {
            return leg.depTime
        }
        val baseDep = leg.depTime ?: return leg.arrTime
        val remStops = leg.tripRemainingStops
        val remMins = leg.tripRemainingMinutes
        if (remStops.isNotEmpty() && remStops.size == remMins.size) {
            val idx = remStops.indexOfFirst { isTakaoStation(it) }
            if (idx >= 0) {
                return baseDep.plusMinutes(remMins[idx].toLong())
            }
        }
        val legStops = leg.intermediateStops
        val legMins = leg.stopArrMinutes
        if (legStops.isNotEmpty() && legStops.size == legMins.size) {
            val idx = if (stopIndex in legStops.indices && isTakaoStation(legStops[stopIndex])) {
                stopIndex
            } else {
                legStops.indexOfFirst { isTakaoStation(it) }
            }
            if (idx >= 0) {
                return baseDep.plusMinutes(legMins[idx].toLong())
            }
        }
        return leg.arrTime ?: leg.depTime
    }

    /**
     * Yahoo!乗換案内 検証済みテーブル（tripNo / 列車番号 / 平日・土休日別時刻表）および SQLite DB から
     * 高尾駅の正確な到着番線（1〜4番線／京王5・6番線）と開扉方向（左側／右側）を解決する
     */
    fun resolveTakaoArrival(
        db: SQLiteDatabase? = cachedDb,
        tripNo: Long = 0L,
        arrivalTime: LocalDateTime? = null,
        lineName: String = "",
        trainType: String = "",
        headsign: String = "",
        fromName: String = "",
        toName: String = "",
        stops: List<String> = emptyList(),
        takaoStopIndex: Int = -1,
        rawPlatformHint: String? = null
    ): TakaoArrivalGuidance {
        val direction = detectApproachDirection(lineName, headsign, stops, takaoStopIndex, fromName, toName)
        val cleanHead = headsign
            .removeSuffix("行")
            .removeSuffix("ゆき")
            .removeSuffix("方面")
            .removeSuffix("駅")
            .substringBefore("(")
            .substringBefore("（")
            .trim()
        val cleanFrom = fromName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val isTerminating = cleanHead == "高尾" || (stops.isNotEmpty() && isTakaoStation(stops.last()))
        val isTakaoOriginDown = (cleanFrom == "高尾") && direction == TakaoApproachDirection.DOWN_FROM_TOKYO && !isTerminating

        // 0. 京王高尾線の場合（5・6番線）
        if (direction == TakaoApproachDirection.KEIO_DOWN || direction == TakaoApproachDirection.KEIO_UP) {
            val hintPlat = rawPlatformHint?.let { Regex("""([56])""").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
            val keioPlat = hintPlat ?: if (direction == TakaoApproachDirection.KEIO_UP) 5 else 6
            val isLeft = isLeftDoorAtTakao(keioPlat, direction)
            return TakaoArrivalGuidance(
                platformNumber = keioPlat,
                platformText = "${keioPlat}番線",
                isLeftDoor = isLeft,
                doorSide = if (isLeft) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT,
                doorSideLabel = if (isLeft) "左側" else "右側",
                islandPlatformName = "京王線 5・6番線ホーム",
                approachDirection = direction,
                isTerminatingAtTakao = isTerminating
            )
        }

        var resolvedPlatform: Int? = null
        val isHoliday = isHolidaySchedule(arrivalTime)
        val activeDb = db ?: cachedDb

        // 1. 高尾駅自体の明示的な番線ヒント ("1"〜"4", "4番線" など) がある場合はそれを採用
        if (!rawPlatformHint.isNullOrBlank()) {
            val m = Regex("""([1-4])""").find(rawPlatformHint)
            if (m != null) {
                resolvedPlatform = m.groupValues[1].toIntOrNull()
            }
        }

        // 2. takao_arrival_platforms テーブルの trip_no 完全一致照合
        if (resolvedPlatform == null && tripNo != 0L && activeDb != null && activeDb.isOpen) {
            runCatching {
                activeDb.rawQuery(
                    "SELECT platform FROM takao_arrival_platforms WHERE trip_no = $tripNo LIMIT 1",
                    null
                ).use { c ->
                    if (c.moveToFirst()) {
                        val p = c.getInt(0)
                        if (p in 1..4) resolvedPlatform = p
                    }
                }
            }
        }

        // 3. Yahoo!乗換案内 検証済み trip_no マップで完全一致照合（フォールバック）
        if (resolvedPlatform == null && tripNo != 0L) {
            verifiedPlatformByTripNo[tripNo]?.let { p ->
                if (p in 1..4) resolvedPlatform = p
            }
        }

        // 4. DBが利用可能な場合、trips.trip_id から列車番号 (例: "1787T") を抽出して Yahoo!乗換案内マップと照合
        if (resolvedPlatform == null && tripNo != 0L && activeDb != null && activeDb.isOpen) {
            runCatching {
                activeDb.rawQuery(
                    "SELECT trip_id, service_id FROM trips WHERE trip_no = $tripNo LIMIT 1",
                    null
                ).use { c ->
                    if (c.moveToFirst()) {
                        val tripId = c.getString(0) ?: ""
                        val serviceId = c.getString(1) ?: ""
                        val holFromService = serviceId.contains("JR_1") ||
                                serviceId.uppercase().let { u -> u.contains("HOL") || u.contains("SAT") || u.contains("SUN") || u.contains("WEEKEND") }
                        val effectiveHol = if (serviceId.isNotBlank()) holFromService else isHoliday
                        val vendorMatch = Regex("""(\d{3,4}[A-Z])""").find(tripId)
                        val vendorId = vendorMatch?.groupValues?.getOrNull(1) ?: ""
                        if (vendorId.isNotEmpty() && direction == TakaoApproachDirection.DOWN_FROM_TOKYO && !isTakaoOriginDown) {
                            val map = if (effectiveHol) holidayDownPlatformByTrainNumber else weekdayDownPlatformByTrainNumber
                            val exactPlat = map[vendorId]
                            if (exactPlat != null && exactPlat in 1..4) {
                                resolvedPlatform = exactPlat
                            } else {
                                // JR_CHUO_EXT等で末尾記号が異なる直通便（例: 1725M ↔ 1725T, 1709M ↔ 1709H）は数字部分で照合
                                val numOnly = vendorId.dropLast(1)
                                val altPlat = map["${numOnly}T"] ?: map["${numOnly}H"] ?: map["${numOnly}M"]
                                if (altPlat != null && altPlat in 1..4) {
                                    resolvedPlatform = altPlat
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. takao_arrival_platforms テーブルから曜日・方向・秒数で最近傍の到着便を照合
        //    ※ 高尾始発の中央本線下り（211系普通 甲府・小淵沢・松本・大月行）は東京方面からの到着便ではないため除外
        if (resolvedPlatform == null && arrivalTime != null && activeDb != null && activeDb.isOpen && !isTakaoOriginDown) {
            val sec = arrivalTime.toLocalTime().toSecondOfDay()
            val dirClause = if (direction == TakaoApproachDirection.UP_FROM_OTSUKI) "direction IN ('UP', 'ORIGIN_UP')" else "direction = 'DOWN'"
            val dayCode = if (isHoliday) "HOL" else "WKD"
            runCatching {
                activeDb.rawQuery(
                    "SELECT platform FROM takao_arrival_platforms " +
                            "WHERE day_type = '$dayCode' AND $dirClause AND ABS(arr_sec - $sec) <= 240 " +
                            "ORDER BY ABS(arr_sec - $sec) ASC LIMIT 1",
                    null
                ).use { c ->
                    if (c.moveToFirst()) {
                        val p = c.getInt(0)
                        if (p in 1..4) resolvedPlatform = p
                    }
                }
            }
        }

        // 6. Yahoo!乗換案内 検証済み 平日/土休日別・分単位ダイヤテーブルから特定
        if (resolvedPlatform == null && arrivalTime != null) {
            resolvedPlatform = resolveFromBuiltInDiagram(
                direction = direction,
                arrivalTime = arrivalTime,
                trainType = trainType,
                headsign = cleanHead,
                fromName = cleanFrom,
                isTerminating = isTerminating,
                isHoliday = isHoliday
            )
        }

        val finalPlat = (resolvedPlatform ?: resolveFallbackTrack(direction, trainType, isTerminating, isTakaoOriginDown)).coerceIn(1, 4)
        val isLeft = isLeftDoorAtTakao(finalPlat, direction)
        val islandName = if (finalPlat <= 2) {
            "1・2番線ホーム（北口直結）"
        } else {
            "3・4番線ホーム（天狗像側）"
        }

        return TakaoArrivalGuidance(
            platformNumber = finalPlat,
            platformText = "${finalPlat}番線",
            isLeftDoor = isLeft,
            doorSide = if (isLeft) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT,
            doorSideLabel = if (isLeft) "左側" else "右側",
            islandPlatformName = islandName,
            approachDirection = direction,
            isTerminatingAtTakao = isTerminating
        )
    }

    private fun resolveFromBuiltInDiagram(
        direction: TakaoApproachDirection,
        arrivalTime: LocalDateTime,
        trainType: String,
        headsign: String,
        fromName: String,
        isTerminating: Boolean,
        isHoliday: Boolean
    ): Int? {
        // 特急（成田エクスプレス・はちおうじ・あずさ・かいじ等）
        if (trainType.contains("特急") || trainType.contains("エクスプレス") || trainType.contains("はちおうじ")) {
            return if (direction == TakaoApproachDirection.UP_FROM_OTSUKI) 2 else 4
        }

        val totalMin = arrivalTime.hour * 60 + arrivalTime.minute

        // 高尾始発で東京・新宿方面へ向かう上り列車の場合
        if (fromName == "高尾" && direction == TakaoApproachDirection.UP_FROM_OTSUKI) {
            val depMap = if (isHoliday) holidayUpDepartureTrackByMinute else weekdayUpDepartureTrackByMinute
            findNearestMinuteTrack(depMap, totalMin, maxDiff = 2)?.let { return it }
        }

        // 上り（相模湖・大月・甲府方面から高尾着）
        if (direction == TakaoApproachDirection.UP_FROM_OTSUKI) {
            val upMap = if (isHoliday) holidayUpArrivalFromOtsukiTrackByMinute else weekdayUpArrivalFromOtsukiTrackByMinute
            findNearestMinuteTrack(upMap, totalMin, maxDiff = 3)?.let { return it }
            return if (!isTerminating) 2 else 3
        }

        // 高尾始発で甲府・小淵沢・松本・大月方面へ向かう下り普通列車（211系6両）は
        // 主に2番線（または3番線）から発車する（東京直通4番線と混同しない）
        if (fromName == "高尾" && direction == TakaoApproachDirection.DOWN_FROM_TOKYO && !isTerminating) {
            return 2
        }

        // 下り（西八王子・八王子・立川・東京方面から高尾着）
        val primaryDownMap = if (isHoliday) holidayDownArrivalTrackByMinute else weekdayDownArrivalTrackByMinute
        val secondaryDownMap = if (isHoliday) weekdayDownArrivalTrackByMinute else holidayDownArrivalTrackByMinute

        // まず当日ダイヤ（土休日 or 平日）で ±2分以内の最も近い便を検索
        findNearestMinuteTrack(primaryDownMap, totalMin, maxDiff = 2)?.let { return it }
        // 次に反対ダイヤで ±1分以内を検索
        findNearestMinuteTrack(secondaryDownMap, totalMin, maxDiff = 1)?.let { return it }

        return null
    }

    private fun findNearestMinuteTrack(map: Map<Int, Int>, targetMin: Int, maxDiff: Int): Int? {
        map[targetMin]?.let { return it }
        var bestTrack: Int? = null
        var bestDiff = maxDiff + 1
        for ((regMin, track) in map) {
            val d = abs(targetMin - regMin)
            if (d < bestDiff) {
                bestDiff = d
                bestTrack = track
            }
        }
        return bestTrack
    }

    private fun resolveFallbackTrack(
        direction: TakaoApproachDirection,
        trainType: String,
        isTerminating: Boolean,
        isTakaoOriginDown: Boolean = false
    ): Int {
        if (trainType.contains("特急") || trainType.contains("エクスプレス")) {
            return if (direction == TakaoApproachDirection.UP_FROM_OTSUKI) 2 else 4
        }
        if (direction == TakaoApproachDirection.UP_FROM_OTSUKI) {
            return if (isTerminating) 3 else 2
        }
        if (isTakaoOriginDown) {
            return 2
        }
        return if (isTerminating) 1 else 4
    }
}
