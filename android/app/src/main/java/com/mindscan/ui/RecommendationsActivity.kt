
package com.mindscan.ui

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.card.MaterialCardView
import com.mindscan.R

/**
 * RecommendationsActivity — dedicated screen for AI recommendations.
 * Launched from DashboardFragment after a prediction completes.
 */
class RecommendationsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_recommendations)

        val stressLevel = intent.getStringExtra("stress_level") ?: "Unknown"
        val stressScore = intent.getDoubleExtra("stress_score", 0.0)
        val digitalScore = intent.getDoubleExtra("digital_score", 0.0)
        val lifestyleScore = intent.getDoubleExtra("lifestyle_score", 0.0)
        val insight = intent.getStringExtra("insight") ?: ""

        val reasons =
            intent.getStringArrayListExtra("reasons") ?: arrayListOf()

        val recommendations =
            intent.getStringArrayListExtra("recommendations") ?: arrayListOf()

        // Back button
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        // Stress level badge
        val tvBadge = findViewById<TextView>(R.id.tvRecStressLevel)

        val (levelColor, levelText) = when (stressLevel) {
            "High" -> Pair("#EF4444", "🔴  HIGH STRESS")
            "Medium" -> Pair("#F59E0B", "🟡  MEDIUM STRESS")
            else -> Pair("#22C55E", "🟢  LOW STRESS")
        }

        tvBadge.text = levelText
        tvBadge.setTextColor(Color.parseColor(levelColor))

        // Score summary
        val tvCombinedScore =
            findViewById<TextView>(R.id.tvRecCombinedScore)

        tvCombinedScore.text = "${stressScore.toInt()}/100"
        tvCombinedScore.setTextColor(Color.parseColor(levelColor))

        findViewById<TextView>(R.id.tvRecDigitalScore).text =
            "📱 Digital: ${digitalScore.toInt()}/100"

        findViewById<TextView>(R.id.tvRecLifestyleScore).text =
            "😴 Lifestyle: ${lifestyleScore.toInt()}/100"

        // Insight
        val tvInsight = findViewById<TextView>(R.id.tvRecInsight)

        if (insight.isNotBlank()) {
            tvInsight.text = insight
            tvInsight.isVisible = true
        } else {
            tvInsight.isVisible = false
        }

        // Reasons
        val layoutReasons =
            findViewById<LinearLayout>(R.id.layoutReasons)

        if (reasons.isNotEmpty()) {
            reasons.forEach { reason ->
                val reasonView = TextView(this).apply {
                    text = "• $reason"
                    textSize = 13f
                    setTextColor(Color.parseColor("#AAAACC"))

                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).also {
                        it.bottomMargin =
                            (6 * resources.displayMetrics.density).toInt()
                    }
                }

                layoutReasons.addView(reasonView)
            }
        } else {
            layoutReasons.isVisible = false
            findViewById<TextView>(R.id.tvReasonsLabel).isVisible = false
        }

        // AI Recommendations
        val layoutRecs =
            findViewById<LinearLayout>(R.id.layoutRecommendations)

        if (recommendations.isNotEmpty()) {
            recommendations.forEachIndexed { index, recommendation ->
                layoutRecs.addView(
                    buildRecCard(
                        text = recommendation,
                        number = index + 1,
                        accentColor = levelColor
                    )
                )
            }
        } else {
            layoutRecs.addView(TextView(this).apply {
                text = "No recommendations available."
                textSize = 13f
                setTextColor(Color.parseColor("#666688"))

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
        }
    }

    private fun buildRecCard(
        text: String,
        number: Int,
        accentColor: String
    ): View {

        val dp = resources.displayMetrics.density

        // Recommendation card
        val card = MaterialCardView(this).apply {

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also {
                it.bottomMargin = (10 * dp).toInt()
            }

            // Use explicit setter methods for MaterialCardView properties.
            setRadius(14 * dp)
            setCardElevation(0f)
            setCardBackgroundColor(Color.parseColor("#16163A"))
            setStrokeColor(Color.parseColor("#2A2A5E"))
            setStrokeWidth((1 * dp).toInt())
        }

        // Inner horizontal layout
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL

            val padding = (14 * dp).toInt()
            setPadding(padding, padding, padding, padding)
        }

        // Number badge

        val badge = TextView(this).apply {
            setText(number.toString())
            textSize = 13f
            setTextColor(Color.parseColor(accentColor))
            setTypeface(null, android.graphics.Typeface.BOLD)

            layoutParams = LinearLayout.LayoutParams(
                (32 * dp).toInt(),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }


        // Recommendation text

        val recommendationText = TextView(this).apply {
            setText(text)
            setTextSize(13f)
            setTextColor(Color.parseColor("#DDDDEE"))
            setLineSpacing(4 * dp, 1f)

            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }


        inner.addView(badge)
        inner.addView(recommendationText)
        card.addView(inner)

        return card
    }
}
