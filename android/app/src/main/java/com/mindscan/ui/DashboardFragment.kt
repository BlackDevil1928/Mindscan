package com.mindscan.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.*
import android.widget.*
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.github.mikephil.charting.components.LimitLine
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.*
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import com.mindscan.databinding.FragmentDashboardBinding
import com.mindscan.network.*
import com.mindscan.util.BehaviorCollector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class DashboardFragment : Fragment() {

    private var _binding: FragmentDashboardBinding? = null
    private val binding get() = _binding!!

    // Store last result to pass to RecommendationsActivity
    private var lastResult: StressPredictResponse? = null

    private val refreshHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            loadUsageCards()
            refreshHandler.postDelayed(this, 60_000L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        setHeaderDate()
        setupSliders()
        restoreSavedInputs()
        checkPermissionBanner()
        loadUsageCards()
        loadStressHistoryChart()

        binding.btnAnalyze.setOnClickListener { submitPrediction() }
        binding.btnGrantUsage.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        binding.btnRetry.setOnClickListener { submitPrediction() }
        binding.btnViewRecommendations.setOnClickListener { openRecommendations() }
    }

    override fun onResume() {
        super.onResume()
        checkPermissionBanner()
        loadUsageCards()
        refreshHandler.postDelayed(refreshRunnable, 60_000L)
    }

    override fun onPause() {
        super.onPause()
        refreshHandler.removeCallbacks(refreshRunnable)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        refreshHandler.removeCallbacks(refreshRunnable)
        _binding = null
    }

    // ── Header date ─────────────────────────────────────────────────────────────

    private fun setHeaderDate() {
        val fmt = DateTimeFormatter.ofPattern("dd MMM yyyy")
        binding.tvHeaderDate.text = LocalDate.now().format(fmt)
    }

    // ── Sliders ──────────────────────────────────────────────────────────────────

    private fun setupSliders() {
        binding.sliderSleepQuality.addOnChangeListener { _, value, _ ->
            binding.tvSleepQualityValue.text = value.toInt().toString()
        }
        binding.sliderMentalFatigue.addOnChangeListener { _, value, _ ->
            binding.tvMentalFatigueValue.text = value.toInt().toString()
        }
    }

    // ── Restore saved inputs ─────────────────────────────────────────────────────

    private fun restoreSavedInputs() {
        val prefs = requireContext().getSharedPreferences("mindscan_daily_prefs", Context.MODE_PRIVATE)
        val savedSleep    = prefs.getFloat("sleep_duration", 0f)
        val savedSteps    = prefs.getFloat("daily_steps", 0f)
        val savedAge      = prefs.getFloat("age", 0f)
        val savedPhysical = prefs.getFloat("physical_activity", 30f)
        val savedCaffeine = prefs.getFloat("caffeine", 2f)
        val savedPhone    = prefs.getFloat("phone_before_sleep", 30f)
        val savedQuality  = prefs.getFloat("sleep_quality", 6f)
        val savedFatigue  = prefs.getFloat("mental_fatigue", 5f)
        val savedGender   = prefs.getInt("gender", 0)

        if (savedSleep > 0)  binding.etSleepHours.setText(savedSleep.toString())
        if (savedSteps > 0)  binding.etDailySteps.setText(savedSteps.toInt().toString())
        if (savedAge > 0)    binding.etAge.setText(savedAge.toInt().toString())
        binding.etPhysicalActivity.setText(savedPhysical.toInt().toString())
        binding.etCaffeine.setText(savedCaffeine.toString())
        binding.etPhoneBeforeSleep.setText(savedPhone.toInt().toString())
        binding.sliderSleepQuality.value  = savedQuality.coerceIn(1f, 10f)
        binding.sliderMentalFatigue.value = savedFatigue.coerceIn(1f, 10f)
        binding.tvSleepQualityValue.text  = savedQuality.toInt().toString()
        binding.tvMentalFatigueValue.text = savedFatigue.toInt().toString()
        if (savedGender == 1) binding.radioMale.isChecked = true
        else binding.radioFemale.isChecked = true
    }

    // ── Permission banner ────────────────────────────────────────────────────────

    private fun checkPermissionBanner() {
        val hasPermission = BehaviorCollector.hasUsagePermission(requireContext())
        binding.cardPermissionBanner.isVisible = !hasPermission
        binding.layoutUsageSection.isVisible   =  hasPermission
        if (!hasPermission) binding.cardSocialBreakdown.isVisible = false
    }

    // ── Usage cards ──────────────────────────────────────────────────────────────

    private fun loadUsageCards() {
        if (!BehaviorCollector.hasUsagePermission(requireContext())) return
        lifecycleScope.launch {
            val apps     = withContext(Dispatchers.IO) { BehaviorCollector.getAppUsageList(requireContext()) }
            val totalHrs = withContext(Dispatchers.IO) { BehaviorCollector.getTodayScreenTimeHours(requireContext()) }
            val appHours = BehaviorCollector.buildAppHoursMap(apps)
            if (!isAdded) return@launch

            binding.tvTodayScreenTime.text = String.format("%.1f h total", totalHrs)

            // Social media breakdown
            val instaMin   = ((appHours["instagram"]    ?: 0.0) * 60).toInt()
            val youtubeMin = ((appHours["youtube"]      ?: 0.0) * 60).toInt()
            val waMin      = ((appHours["whatsapp"]     ?: 0.0) * 60).toInt()
            val tiktokMin  = ((appHours["tiktok"]       ?: 0.0) * 60).toInt()
            val socialTotal = (appHours["social_media"] ?: 0.0) + (appHours["entertainment"] ?: 0.0)

            binding.tvSocialTotal.text = String.format("%.1fh total", socialTotal)

            val maxMin = maxOf(instaMin, youtubeMin, waMin, tiktokMin, 60)
            fun fmt(m: Int): String = if (m >= 60) "${m/60}h ${m%60}m" else "${m}m"
            fun pct(m: Int): Int = ((m.toFloat() / maxMin) * 100).toInt().coerceIn(0, 100)
            fun barColor(m: Int, threshold: Int): Int =
                if (m > threshold) Color.parseColor("#EF4444") else Color.parseColor("#7C3AED")

            binding.tvInstagramTime.text = fmt(instaMin)
            binding.barInstagram.progress = pct(instaMin)
            binding.barInstagram.progressDrawable?.setColorFilter(barColor(instaMin, 90), android.graphics.PorterDuff.Mode.SRC_IN)
            binding.tvInstagramWarn.isVisible = instaMin > 90
            binding.tvInstagramTime.setTextColor(barColor(instaMin, 90))

            binding.tvYoutubeTime.text = fmt(youtubeMin)
            binding.barYoutube.progress = pct(youtubeMin)
            binding.barYoutube.progressDrawable?.setColorFilter(barColor(youtubeMin, 120), android.graphics.PorterDuff.Mode.SRC_IN)
            binding.tvYoutubeWarn.isVisible = youtubeMin > 120
            binding.tvYoutubeTime.setTextColor(barColor(youtubeMin, 120))

            binding.tvWhatsappTime.text = fmt(waMin)
            binding.barWhatsapp.progress = pct(waMin)
            binding.barWhatsapp.progressDrawable?.setColorFilter(Color.parseColor("#7C3AED"), android.graphics.PorterDuff.Mode.SRC_IN)

            binding.tvTiktokTime.text = fmt(tiktokMin)
            binding.barTiktok.progress = pct(tiktokMin)
            binding.barTiktok.progressDrawable?.setColorFilter(barColor(tiktokMin, 90), android.graphics.PorterDuff.Mode.SRC_IN)
            binding.tvTiktokWarn.isVisible = tiktokMin > 90
            binding.tvTiktokTime.setTextColor(barColor(tiktokMin, 90))

            binding.cardSocialBreakdown.isVisible = true

            // All apps list
            binding.layoutUsageCards.removeAllViews()
            if (apps.isEmpty()) {
                binding.tvNoUsageData.isVisible = true
                binding.tvNoUsageData.text = "No app usage data yet today.\nUse your apps for at least 1 min to see them here."
            } else {
                binding.tvNoUsageData.isVisible = false
                val maxMinutes = apps.firstOrNull()?.usageMinutes ?: 1L
                apps.take(10).forEach { app ->
                    binding.layoutUsageCards.addView(buildAppCard(app, maxMinutes))
                }
            }
        }
    }

    private fun buildAppCard(app: AppUsageInfo, maxMinutes: Long): View {
        val ctx = requireContext()
        val dp  = resources.displayMetrics.density
        val hrs = app.usageMinutes / 60
        val min = app.usageMinutes % 60
        val timeStr = if (hrs > 0) "${hrs}h ${min}m" else "${min}m"
        val pct = if (maxMinutes > 0) (app.usageMinutes * 100 / maxMinutes).toInt() else 0

        val isOveruse = when (app.category) {
            "Social Media"  -> app.usageMinutes > 120
            "Gaming"        -> app.usageMinutes > 90
            "Entertainment" -> app.usageMinutes > 120
            else            -> false
        }
        val cardColor = if (isOveruse) Color.parseColor("#1E0A0A") else Color.parseColor("#16163A")
        val timeColor = if (isOveruse) Color.parseColor("#EF4444") else Color.parseColor("#7C3AED")
        val barColor  = if (isOveruse) Color.parseColor("#EF4444") else Color.parseColor("#7C3AED")

        val card = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = (6 * dp).toInt() }
            radius        = 10 * dp
            cardElevation = 0f
            setCardBackgroundColor(cardColor)
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt(); setPadding(p, p, p, p)
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.bottomMargin = (3 * dp).toInt() }
        }
        row.addView(TextView(ctx).apply {
            text = "${getCategoryEmoji(app.category)}  ${app.appName}"
            textSize = 13f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(ctx).apply {
            text = timeStr; textSize = 13f; setTextColor(timeColor)
            if (isOveruse) setTypeface(null, android.graphics.Typeface.BOLD)
        })
        val progress = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = pct
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (5 * dp).toInt()
            ).also { it.topMargin = (2 * dp).toInt(); it.bottomMargin = (3 * dp).toInt() }
            progressDrawable.setColorFilter(barColor, android.graphics.PorterDuff.Mode.SRC_IN)
        }
        val bottomRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        bottomRow.addView(TextView(ctx).apply {
            text = app.category; textSize = 10f; setTextColor(Color.parseColor("#555577"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (isOveruse) {
            bottomRow.addView(TextView(ctx).apply {
                text = "⚠️ Overuse"; textSize = 10f
                setTextColor(Color.parseColor("#EF4444"))
            })
        }
        inner.addView(row); inner.addView(progress); inner.addView(bottomRow)
        card.addView(inner)
        return card
    }

    private fun getCategoryEmoji(category: String) = when (category) {
        "Social Media"  -> "📱"; "Entertainment" -> "🎬"; "Gaming"       -> "🎮"
        "Browser"       -> "🌐"; "Messaging"     -> "💬"; "Productivity" -> "💼"
        "Email"         -> "📧"; "Navigation"    -> "🗺️"; "Photos"       -> "📷"
        else            -> "📂"
    }

    // ── Score card update ────────────────────────────────────────────────────────

    private fun updateScoreCard(result: StressPredictResponse) {
        val level      = result.stressLevel ?: "Unknown"
        val score      = result.stressScore ?: 0.0
        val confidence = result.confidence  ?: 0.0
        val digital    = result.digitalStressScore ?: 0.0
        val lifestyle  = result.lifestyleScore ?: 0.0

        binding.tvScoreNumber.text = score.toInt().toString()

        val (levelColor, levelText) = when (level) {
            "High"   -> Pair("#EF4444", "🔴  HIGH STRESS")
            "Medium" -> Pair("#F59E0B", "🟡  MEDIUM STRESS")
            else     -> Pair("#22C55E", "🟢  LOW STRESS")
        }
        binding.tvScoreNumber.setTextColor(Color.parseColor(levelColor))
        binding.tvScoreLevel.text = levelText
        binding.tvScoreLevel.setTextColor(Color.parseColor(levelColor))

        binding.scoreProgressBar.progress = score.toInt()
        binding.scoreProgressBar.progressDrawable.mutate()
            .setColorFilter(Color.parseColor(levelColor), android.graphics.PorterDuff.Mode.SRC_IN)

        binding.tvConfidence.text = "%.0f%% confident".format(confidence * 100)
        binding.tvScoreTimestamp.text = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("HH:mm"))

        val insight = result.insight ?: ""
        if (insight.isNotBlank()) {
            binding.tvScoreInsight.text = insight
            binding.tvScoreInsight.isVisible = true
        }

        // Score breakdown card
        binding.tvDigitalScoreBreakdown.text = "${digital.toInt()}/100"
        binding.tvLifestyleScoreBreakdown.text = "${lifestyle.toInt()}/100"
        binding.cardScoreBreakdown.isVisible = true

        // Show View AI Recommendations button
        binding.btnViewRecommendations.isVisible = true
    }

    private fun updateScoreCardFromHistory(item: StressHistoryItem) {
        val level      = item.stressLevel ?: "Unknown"
        val score      = item.stressScore ?: 0.0
        val confidence = item.confidence  ?: 0.0

        binding.tvScoreNumber.text = score.toInt().toString()

        val (levelColor, levelText) = when (level) {
            "High"   -> Pair("#EF4444", "🔴  HIGH STRESS")
            "Medium" -> Pair("#F59E0B", "🟡  MEDIUM STRESS")
            else     -> Pair("#22C55E", "🟢  LOW STRESS")
        }
        binding.tvScoreNumber.setTextColor(Color.parseColor(levelColor))
        binding.tvScoreLevel.text = levelText
        binding.tvScoreLevel.setTextColor(Color.parseColor(levelColor))

        binding.scoreProgressBar.progress = score.toInt()
        binding.scoreProgressBar.progressDrawable.mutate()
            .setColorFilter(Color.parseColor(levelColor), android.graphics.PorterDuff.Mode.SRC_IN)

        binding.tvConfidence.text = "%.0f%% confident".format(confidence * 100)

        try {
            val dt = LocalDateTime.parse(
                item.createdAt.toString().replace(" ", "T"),
                DateTimeFormatter.ISO_DATE_TIME
            )
            binding.tvScoreTimestamp.text = dt.format(DateTimeFormatter.ofPattern("HH:mm, dd MMM"))
        } catch (e: Exception) {
            binding.tvScoreTimestamp.text = "Last result"
        }

        val insight = item.insight ?: ""
        if (insight.isNotBlank()) {
            binding.tvScoreInsight.text = insight
            binding.tvScoreInsight.isVisible = true
        }
    }

    // ── Open Recommendations Screen ──────────────────────────────────────────────

    private fun openRecommendations() {
        val result = lastResult ?: return
        val intent = Intent(requireContext(), RecommendationsActivity::class.java).apply {
            putExtra("stress_level",   result.stressLevel ?: "Unknown")
            putExtra("stress_score",   result.stressScore ?: 0.0)
            putExtra("digital_score",  result.digitalStressScore ?: 0.0)
            putExtra("lifestyle_score",result.lifestyleScore ?: 0.0)
            putExtra("insight",        result.insight ?: "")
            putStringArrayListExtra("reasons",         ArrayList(result.reasons ?: emptyList()))
            putStringArrayListExtra("recommendations", ArrayList(result.recommendations ?: emptyList()))
        }
        startActivity(intent)
    }

    // ── History Chart ────────────────────────────────────────────────────────────

    private fun loadStressHistoryChart() {
        lifecycleScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    ApiClient.getApiService().getHistory()
                }
                if (!isAdded) return@launch
                if (response.isSuccessful && response.body()?.success == true) {
                    val history = response.body()!!.history ?: emptyList()
                    if (history.isNotEmpty()) {
                        updateScoreCardFromHistory(history.first())
                        renderHistoryChart(history.take(7).reversed())
                        binding.cardStressChart.isVisible = true
                    }
                }
            } catch (e: Exception) {
                // chart is optional
            }
        }
    }

    private fun renderHistoryChart(history: List<StressHistoryItem>) {
        val scores = history.map { it.stressScore.toFloat() }

        val (trendEmoji, trendText, trendColor) = if (scores.size >= 2) {
            val lastScore = scores.last()
            val prevAvg   = scores.dropLast(1).average().toFloat()
            val delta     = lastScore - prevAvg
            when {
                delta > 5f  -> Triple("📈", "Trending Higher", "#EF4444")
                delta < -5f -> Triple("📉", "Improving",       "#22C55E")
                else        -> Triple("➡️", "Stable",           "#F59E0B")
            }
        } else Triple("📊", "Not enough data", "#7C3AED")

        binding.tvTrend.text      = trendEmoji
        binding.tvTrendLabel.text = trendText
        binding.tvTrendLabel.setTextColor(Color.parseColor(trendColor))
        binding.tvChartTrend.text = "$trendEmoji $trendText"
        binding.tvChartTrend.setTextColor(Color.parseColor(trendColor))

        val avg  = scores.average()
        val high = scores.maxOrNull() ?: 0f
        val low  = scores.minOrNull() ?: 0f
        binding.tvAvgScore.text  = avg.toInt().toString()
        binding.tvHighScore.text = high.toInt().toString()
        binding.tvLowScore.text  = low.toInt().toString()
        binding.layoutChartSummary.isVisible = true

        val entries = scores.mapIndexed { i, v -> Entry(i.toFloat(), v) }
        val dataSet = LineDataSet(entries, "Stress Score").apply {
            color         = Color.parseColor("#7C3AED")
            lineWidth     = 2.5f
            setCircleColor(Color.parseColor("#7C3AED"))
            circleRadius  = 5f
            circleHoleColor   = Color.parseColor("#0A0A12")
            circleHoleRadius  = 2.5f
            setDrawValues(true)
            valueTextColor = Color.parseColor("#CCCCCC")
            valueTextSize  = 9f
            valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float) = value.toInt().toString()
            }
            mode           = LineDataSet.Mode.CUBIC_BEZIER
            cubicIntensity = 0.2f
            setDrawFilled(true)
            fillColor  = Color.parseColor("#7C3AED")
            fillAlpha  = 40
            circleColors = history.map { item ->
                when (item.stressLevel) {
                    "High"   -> Color.parseColor("#EF4444")
                    "Medium" -> Color.parseColor("#F59E0B")
                    else     -> Color.parseColor("#22C55E")
                }
            }
        }

        val labels = history.map { item ->
            try {
                val dt = LocalDateTime.parse(
                    item.createdAt.replace(" ", "T"),
                    DateTimeFormatter.ISO_DATE_TIME
                )
                "${dt.dayOfMonth}/${dt.monthValue}"
            } catch (e: Exception) { item.createdAt.take(5) }
        }

        binding.lineChartHistory.apply {
            data = LineData(dataSet)
            description.isEnabled = false
            legend.isEnabled = false
            setDrawGridBackground(false)
            setBackgroundColor(Color.TRANSPARENT)
            setTouchEnabled(false)
            extraBottomOffset = 4f
            axisLeft.apply {
                axisMinimum = 0f; axisMaximum = 100f
                textColor = Color.parseColor("#555577")
                gridColor = Color.parseColor("#1E1E3A")
                setDrawGridLines(true)
                removeAllLimitLines()
                addLimitLine(LimitLine(55f, "Medium").apply {
                    lineColor = Color.parseColor("#F59E0B"); lineWidth = 1f
                    textColor = Color.parseColor("#F59E0B"); textSize = 8f
                    enableDashedLine(8f, 5f, 0f)
                })
                addLimitLine(LimitLine(80f, "High").apply {
                    lineColor = Color.parseColor("#EF4444"); lineWidth = 1f
                    textColor = Color.parseColor("#EF4444"); textSize = 8f
                    enableDashedLine(8f, 5f, 0f)
                })
            }
            axisRight.isEnabled = false
            xAxis.apply {
                position       = XAxis.XAxisPosition.BOTTOM
                valueFormatter = IndexAxisValueFormatter(labels)
                granularity    = 1f
                setDrawGridLines(false)
                textColor = Color.parseColor("#555577")
                textSize  = 9f
            }
            animateX(600)
            invalidate()
        }
    }

    // ── Save prefs ───────────────────────────────────────────────────────────────

    private fun saveProfileToPrefs(
        sleepHours: Double, sleepQuality: Double,
        physActivity: Double, steps: Double,
        mentalFatigue: Double, caffeine: Double,
        phoneMin: Double, age: Double, gender: Int
    ) {
        requireContext().getSharedPreferences("mindscan_daily_prefs", Context.MODE_PRIVATE)
            .edit().apply {
                putFloat("sleep_duration",     sleepHours.toFloat())
                putFloat("sleep_quality",      sleepQuality.toFloat())
                putFloat("physical_activity",  physActivity.toFloat())
                putFloat("daily_steps",        steps.toFloat())
                putFloat("mental_fatigue",     mentalFatigue.toFloat())
                putFloat("caffeine",           caffeine.toFloat())
                putFloat("phone_before_sleep", phoneMin.toFloat())
                putFloat("age",                age.toFloat())
                putInt("gender",               gender)
            }.apply()
    }

    // ── Prediction ───────────────────────────────────────────────────────────────

    private fun submitPrediction() {
        val sleepHours = binding.etSleepHours.text.toString().toDoubleOrNull()
        val steps      = binding.etDailySteps.text.toString().toDoubleOrNull()
        val age        = binding.etAge.text.toString().toDoubleOrNull()

        if (sleepHours == null || sleepHours <= 0 || sleepHours > 24) {
            binding.etSleepHours.error = "Enter your sleep hours (0.5 – 24)"; return
        }
        if (steps == null || steps < 0) {
            binding.etDailySteps.error = "Enter valid step count"; return
        }
        if (age == null || age < 10 || age > 100) {
            binding.etAge.error = "Enter valid age (10–100)"; return
        }

        setLoading(true)
        binding.cardError.isVisible = false
        binding.btnViewRecommendations.isVisible = false

        lifecycleScope.launch {
            try {
                val screenTime    = withContext(Dispatchers.IO) { BehaviorCollector.getTodayScreenTimeHours(requireContext()) }
                val appUsage      = withContext(Dispatchers.IO) { BehaviorCollector.getAppUsageList(requireContext()) }
                val notifications = withContext(Dispatchers.IO) { BehaviorCollector.getTodayNotificationCount(requireContext()) }
                val appHours      = BehaviorCollector.buildAppHoursMap(appUsage)

                val sleepQuality  = binding.sliderSleepQuality.value.toDouble()
                val mentalFatigue = binding.sliderMentalFatigue.value.toDouble()
                val phoneMin      = binding.etPhoneBeforeSleep.text.toString().toDoubleOrNull() ?: 30.0
                val caffeine      = binding.etCaffeine.text.toString().toDoubleOrNull() ?: 2.0
                val physActivity  = binding.etPhysicalActivity.text.toString().toDoubleOrNull() ?: 30.0
                val gender        = if (binding.radioMale.isChecked) 1 else 0

                saveProfileToPrefs(sleepHours, sleepQuality, physActivity, steps,
                    mentalFatigue, caffeine, phoneMin, age, gender)

                val request = StressPredictRequest(
                    sleepDuration      = sleepHours,
                    sleepQuality       = sleepQuality,
                    physicalActivity   = physActivity,
                    dailySteps         = steps,
                    age                = age,
                    gender             = gender,
                    screenTime         = screenTime,
                    phoneBeforeSleep   = phoneMin,
                    mentalFatigue      = mentalFatigue,
                    caffeineIntake     = caffeine,
                    notifications      = notifications.toDouble(),
                    socialMediaHours   = appHours["social_media"]  ?: 0.0,
                    gamingHours        = appHours["gaming"]        ?: 0.0,
                    productivityHours  = appHours["productivity"]  ?: 0.0,
                    instagramHours     = appHours["instagram"],
                    whatsappHours      = appHours["whatsapp"],
                    youtubeHours       = appHours["youtube"],
                    snapchatHours      = appHours["snapchat"],
                    facebookHours      = appHours["facebook"],
                    tiktokHours        = appHours["tiktok"],
                    entertainmentHours = appHours["entertainment"],
                    messagingHours     = appHours["messaging"]
                )

                val response = withContext(Dispatchers.IO) {
                    ApiClient.getApiService().predict(request)
                }

                if (response.isSuccessful) {
                    val result = response.body()
                    if (result != null && result.success == true) {
                        lastResult = result
                        updateScoreCard(result)
                        view?.post {
                            (view?.parent as? android.widget.ScrollView)?.smoothScrollTo(0, 0)
                        }
                        delay(500)
                        loadStressHistoryChart()
                    } else {
                        showError(result?.message ?: "Prediction failed")
                    }
                } else {
                    showError("Server error (${response.code()}): ${response.errorBody()?.string() ?: ""}")
                }
            } catch (e: UnknownHostException)  { showError("No internet. Check your network.") }
            catch (e: SocketTimeoutException)  { showError("Connection timed out. Is backend running?") }
            catch (e: HttpException)           { showError("HTTP ${e.code()}: ${e.message()}") }
            catch (e: Exception)               { showError(e.localizedMessage ?: "Unexpected error") }
            finally { setLoading(false) }
        }
    }

    // ── UI helpers ───────────────────────────────────────────────────────────────

    private fun setLoading(loading: Boolean) {
        binding.progressBar.isVisible = loading
        binding.btnAnalyze.isEnabled  = !loading
        binding.btnAnalyze.text       = if (loading) "Analysing…" else "⚡  Analyze My Stress"
    }

    private fun showError(message: String) {
        binding.cardError.isVisible = true
        binding.tvErrorMessage.text = message
        binding.btnRetry.isVisible  = true
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }
}
