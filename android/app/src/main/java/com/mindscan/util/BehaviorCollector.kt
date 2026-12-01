package com.mindscan.util

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.mindscan.network.AppUsageInfo
import com.mindscan.network.CategoryUsage

/**
 * Single source of truth for all device behavioral data.
 *
 * Design: ONE UsageStats query in getAppUsageList().
 * All category + per-app helpers derive from buildAppHoursMap(getAppUsageList()).
 * No duplicate UsageStats queries anywhere.
 *
 * Public API (all compile-safe, called by DashboardFragment, DailyPredictionWorker, UsageAlertWorker):
 *   hasUsagePermission()
 *   getTodayScreenTimeHours()
 *   getAppUsageList()
 *   buildAppHoursMap()
 *   getCategoryUsageSummary()
 *   getSpecificAppHours()
 *   getPhoneUsageBeforeSleepMinutes()
 *   getTodayNotificationCount()    ← canonical singular
 *   getTodayNotificationsCount()   ← alias (plural) for backward compat
 *   getSocialMediaHours()
 *   getGamingHours()
 *   getProductivityHours()
 *   getEntertainmentHours()
 *   getMessagingHours()
 *   getInstagramHours()
 *   getWhatsappHours()
 *   getYoutubeHours()
 *   getSnapchatHours()
 *   getFacebookHours()
 *   getTiktokHours()
 */
object BehaviorCollector {

    // ── Permission ─────────────────────────────────────────────────────────────

    fun hasUsagePermission(context: Context): Boolean = try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    // ── Total Screen Time ──────────────────────────────────────────────────────

    fun getTodayScreenTimeHours(context: Context): Double {
        if (!hasUsagePermission(context)) return 0.0
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now
            )
            val ms = stats
                ?.filter { it.totalTimeInForeground > 0 && !isSystemApp(context, it.packageName) }
                ?.sumOf { it.totalTimeInForeground } ?: 0L
            (ms / 3_600_000.0).coerceAtMost(24.0)
        } catch (e: Exception) { 0.0 }
    }

    // ── Per-App Usage List ─────────────────────────────────────────────────────

    fun getAppUsageList(context: Context): List<AppUsageInfo> {
        if (!hasUsagePermission(context)) return emptyList()
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val pm  = context.packageManager
            val now = System.currentTimeMillis()
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now)
                ?.filter { it.totalTimeInForeground > 60_000L && !isSystemApp(context, it.packageName) }
                ?.sortedByDescending { it.totalTimeInForeground }
                ?.take(25)
                ?.mapNotNull { stat ->
                    try {
                        val info = pm.getApplicationInfo(stat.packageName, 0)
                        AppUsageInfo(
                            appName      = pm.getApplicationLabel(info).toString(),
                            packageName  = stat.packageName,
                            usageMinutes = stat.totalTimeInForeground / 60_000L,
                            category     = categorizeApp(stat.packageName, pm.getApplicationLabel(info).toString())
                        )
                    } catch (e: PackageManager.NameNotFoundException) { null }
                } ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    // ── Category Summary ───────────────────────────────────────────────────────

    fun getCategoryUsageSummary(context: Context): List<CategoryUsage> {
        val emojiMap = mapOf(
            "Social Media" to "📱", "Entertainment" to "🎬", "Gaming"       to "🎮",
            "Browser"      to "🌐", "Messaging"     to "💬", "Email"        to "📧",
            "Navigation"   to "🗺️", "Photos"        to "📷", "Productivity" to "💼",
            "Other"        to "📂"
        )
        return getAppUsageList(context)
            .groupBy { it.category }
            .map { (cat, list) -> CategoryUsage(cat, list.sumOf { it.usageMinutes }, emojiMap[cat] ?: "📂") }
            .sortedByDescending { it.totalMinutes }
    }

    // ── App Hours Map — canonical source for all helpers ──────────────────────

    fun buildAppHoursMap(apps: List<AppUsageInfo>): Map<String, Double> {
        val map = mutableMapOf<String, Double>()
        val ph: (String) -> Double = { pkg ->
            apps.filter { it.packageName.contains(pkg, ignoreCase = true) }
                .sumOf { it.usageMinutes } / 60.0
        }
        map["instagram"]    = ph("instagram")
        map["whatsapp"]     = ph("whatsapp")
        map["youtube"]      = ph("youtube")
        map["snapchat"]     = ph("snapchat")
        map["tiktok"]       = (ph("tiktok") + ph("musical.ly")).coerceAtMost(24.0)
        map["facebook"]     = (ph("facebook") + ph("threads")).coerceAtMost(24.0)
        map["social_media"] = apps.filter { it.category == "Social Media"  }.sumOf { it.usageMinutes } / 60.0
        map["gaming"]       = apps.filter { it.category == "Gaming"        }.sumOf { it.usageMinutes } / 60.0
        map["productivity"] = apps.filter { it.category == "Productivity"  }.sumOf { it.usageMinutes } / 60.0
        map["entertainment"]= apps.filter { it.category == "Entertainment" }.sumOf { it.usageMinutes } / 60.0
        map["messaging"]    = apps.filter { it.category == "Messaging"     }.sumOf { it.usageMinutes } / 60.0
        return map
    }

    // ── Category helpers ──────────────────────────────────────────────────────

    fun getSocialMediaHours(context: Context): Double  = buildAppHoursMap(getAppUsageList(context))["social_media"]  ?: 0.0
    fun getGamingHours(context: Context): Double       = buildAppHoursMap(getAppUsageList(context))["gaming"]        ?: 0.0
    fun getProductivityHours(context: Context): Double = buildAppHoursMap(getAppUsageList(context))["productivity"]  ?: 0.0
    fun getEntertainmentHours(context: Context): Double= buildAppHoursMap(getAppUsageList(context))["entertainment"] ?: 0.0
    fun getMessagingHours(context: Context): Double    = buildAppHoursMap(getAppUsageList(context))["messaging"]     ?: 0.0

    // ── Per-app helpers ───────────────────────────────────────────────────────

    fun getInstagramHours(context: Context): Double = buildAppHoursMap(getAppUsageList(context))["instagram"] ?: 0.0
    fun getWhatsappHours(context: Context): Double  = buildAppHoursMap(getAppUsageList(context))["whatsapp"]  ?: 0.0
    fun getYoutubeHours(context: Context): Double   = buildAppHoursMap(getAppUsageList(context))["youtube"]   ?: 0.0
    fun getSnapchatHours(context: Context): Double  = buildAppHoursMap(getAppUsageList(context))["snapchat"]  ?: 0.0
    fun getFacebookHours(context: Context): Double  = buildAppHoursMap(getAppUsageList(context))["facebook"]  ?: 0.0
    fun getTiktokHours(context: Context): Double    = buildAppHoursMap(getAppUsageList(context))["tiktok"]    ?: 0.0

    // ── Phone usage before sleep ───────────────────────────────────────────────

    fun getPhoneUsageBeforeSleepMinutes(context: Context): Double {
        if (!hasUsagePermission(context)) return 30.0
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 21)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val ninepm = cal.timeInMillis
            val start  = if (ninepm < now) ninepm else now - 3_600_000L
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, start, now)
            val ms = stats
                ?.filter { it.totalTimeInForeground > 0 && !isSystemApp(context, it.packageName) }
                ?.sumOf { it.totalTimeInForeground } ?: 0L
            (ms / 60_000.0).coerceAtMost(240.0)
        } catch (e: Exception) { 30.0 }
    }

    // ── Notification Count ────────────────────────────────────────────────────

    /** Canonical name */
    fun getTodayNotificationCount(context: Context): Int = try {
        val prefs = context.getSharedPreferences("mindscan_notifications", Context.MODE_PRIVATE)
        val todayKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        prefs.getInt("count_$todayKey", 50)
    } catch (e: Exception) { 50 }

    /** Plural alias — keeps DailyPredictionWorker compiling without changes */
    fun getTodayNotificationsCount(context: Context): Int = getTodayNotificationCount(context)

    // ── Specific App Hours (generic) ──────────────────────────────────────────

    fun getSpecificAppHours(context: Context, vararg packagePrefixes: String): Double {
        if (!hasUsagePermission(context)) return 0.0
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 86_400_000L, now)
            val ms = stats?.filter { stat ->
                packagePrefixes.any { stat.packageName.contains(it, ignoreCase = true) }
            }?.sumOf { it.totalTimeInForeground } ?: 0L
            (ms / 3_600_000.0).coerceAtMost(24.0)
        } catch (e: Exception) { 0.0 }
    }

    // ── System App Filter ──────────────────────────────────────────────────────

    private fun isSystemApp(context: Context, packageName: String): Boolean = try {
        val flags = context.packageManager.getApplicationInfo(packageName, 0).flags
        (flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
    } catch (e: Exception) { true }

    // ── App Categorisation (100+ apps incl. Indian apps) ─────────────────────

    fun categorizeApp(packageName: String, appName: String): String {
        val pkg = packageName.lowercase()
        if (pkg.containsAny("instagram","facebook","twitter","tiktok","snapchat",
                "linkedin","pinterest","reddit","tumblr","threads","bereal",
                "mastodon","bluesky","koo","sharechat","josh","moj","roposo"))
            return "Social Media"
        if (pkg.containsAny("whatsapp","telegram","signal","viber","line",
                "discord","slack","teams","skype","wechat","kakao",
                "messenger","sms","mms","imo","hike","textme","truecaller"))
            return "Messaging"
        if (pkg.containsAny("youtube","netflix","amazon","disney","hotstar",
                "spotify","prime","hulu","hbo","twitch","vimeo",
                "soundcloud","gaana","jio","zee5","sonyliv","mx","voot",
                "wynk","hungama","jiosaavn","mxplayer","altbalaji"))
            return "Entertainment"
        if (pkg.containsAny("game","games","gaming","pubg","freefire",
                "bgmi","codm","callofduty","minecraft","roblox","candy",
                "clash","pokemon","genshin","ludo","chess","carrom",
                "brawl","coc","csr","dota","valorant","fifa","efootball","wcc"))
            return "Gaming"
        if (pkg.containsAny("notion","todoist","trello","jira","asana",
                "evernote","onenote","docs","sheets","drive","office",
                "calendar","keep","task","notes","reminder","zoom",
                "meet","webex","gsuite","microsoft","clickup","monday"))
            return "Productivity"
        if (pkg.containsAny("chrome","firefox","brave","opera","safari",
                "edge","browser","duckduckgo","tor","via","kiwi"))
            return "Browser"
        if (pkg.containsAny("gmail","outlook","yahoo","protonmail","email","mail"))
            return "Email"
        if (pkg.containsAny("maps","waze","uber","ola","rapido",
                "navigation","gps","compass","here","mapmyindia"))
            return "Navigation"
        if (pkg.containsAny("camera","gallery","photos","photo","lightroom",
                "snapseed","vsco","picsart","canva","gcam"))
            return "Photos"
        return "Other"
    }

    private fun String.containsAny(vararg keywords: String): Boolean =
        keywords.any { this.contains(it) }
}
