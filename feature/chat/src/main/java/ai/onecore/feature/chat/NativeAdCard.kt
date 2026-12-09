package ai.onecore.feature.chat

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ai.onecore.core.design.OneCoreTokens
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import kotlinx.coroutines.delay

@Composable
internal fun NativeAdCard(
    adUnitId: String,
    promptKey: String,
    topicHint: String = "",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var loadedAd by remember { mutableStateOf<NativeAd?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var elapsedSec by remember(promptKey) { mutableIntStateOf(0) }

    LaunchedEffect(promptKey) {
        while (true) {
            delay(1_000L)
            elapsedSec++
        }
    }

    // Policy-safe rotation: reload on new prompt/task or every 60s during long tasks
    LaunchedEffect(promptKey) {
        while (true) {
            delay(60_000L)
            refreshTick++
        }
    }

    LaunchedEffect(adUnitId, promptKey, refreshTick) {
        if (adUnitId.isBlank()) return@LaunchedEffect
        runCatching {
            val loader = AdLoader.Builder(context, adUnitId)
                .forNativeAd { ad ->
                    loadedAd?.destroy()
                    loadedAd = ad
                }
                .withNativeAdOptions(
                    NativeAdOptions.Builder()
                        .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                        .build(),
                )
                .withAdListener(
                    object : AdListener() {
                        override fun onAdFailedToLoad(err: com.google.android.gms.ads.LoadAdError) {
                            android.util.Log.w("NativeAdCard", "Ad failed: code=${err.code} msg=${err.message}")
                        }
                    },
                )
                .build()
            val reqBuilder = AdRequest.Builder()
            extractAdKeywords(topicHint).forEach { kw -> reqBuilder.addKeyword(kw) }
            loader.loadAd(reqBuilder.build())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            loadedAd?.destroy()
            loadedAd = null
        }
    }

    val ad = loadedAd
    val cycleSec = 12
    val remainingSec = cycleSec - (elapsedSec % cycleSec)
    val rotateIndex = elapsedSec / cycleSec
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant.toArgb()
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryArgb = primaryColor.toArgb()
    val onPrimaryArgb = MaterialTheme.colorScheme.onPrimary.toArgb()

    val infiniteTransition = rememberInfiniteTransition(label = "ad_progress")
    val progress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ad_line",
    )

    val featured = remember(topicHint, rotateIndex) { pickContextualResource(topicHint, rotateIndex) }

    Surface(
        onClick = {
            if (ad == null) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(featured.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        },
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (ad == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(
                                color = primaryColor.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(9.dp),
                            ),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        Text(
                            text = featured.badge,
                            style = MaterialTheme.typography.titleSmall,
                            color = primaryColor,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = featured.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${featured.subtitle} · ${remainingSec}s",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = OneCoreTokens.Radii.Pill,
                        color = primaryColor,
                    ) {
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                }
            } else {
                AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { ctx ->
                    val density = ctx.resources.displayMetrics.density
                    fun dp(v: Int) = (v * density).toInt()

                    val adView = NativeAdView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    }

                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    }

                    val iconView = ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                            marginEnd = dp(10)
                        }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = GradientDrawable().apply {
                            cornerRadius = dp(8).toFloat()
                            setColor(surfaceColor)
                        }
                        clipToOutline = true
                    }

                    val textCol = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(8)
                        }
                    }

                    val headlineView = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setTextColor(onSurfaceColor)
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }

                    val subView = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(mutedColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }

                    val ctaView = TextView(ctx).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(onPrimaryArgb)
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(dp(12), dp(5), dp(12), dp(5))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(999).toFloat()
                            setColor(primaryArgb)
                        }
                    }

                    textCol.addView(headlineView)
                    textCol.addView(subView)
                    row.addView(iconView)
                    row.addView(textCol)
                    row.addView(ctaView)
                    adView.addView(row)

                    adView.iconView = iconView
                    adView.headlineView = headlineView
                    adView.bodyView = subView
                    adView.callToActionView = ctaView
                    adView
                },
                update = { adView ->
                    (adView.headlineView as? TextView)?.apply {
                        text = ad.headline ?: "Sponsored"
                        setTextColor(onSurfaceColor)
                    }
                    (adView.bodyView as? TextView)?.apply {
                        val sub = ad.advertiser?.takeIf { it.isNotBlank() } ?: ad.body.orEmpty()
                        text = if (sub.isNotBlank()) "Ad · $sub" else "Sponsored"
                        setTextColor(mutedColor)
                    }
                    (adView.iconView as? ImageView)?.apply {
                        val drawable = ad.icon?.drawable
                        if (drawable != null) {
                            setImageDrawable(drawable)
                            visibility = android.view.View.VISIBLE
                        } else {
                            visibility = android.view.View.GONE
                        }
                    }
                    (adView.callToActionView as? TextView)?.apply {
                        text = ad.callToAction ?: "Open"
                        setTextColor(onPrimaryArgb)
                        background = GradientDrawable().apply {
                            cornerRadius = 999f
                            setColor(primaryArgb)
                        }
                    }
                    adView.setNativeAd(ad)
                },
            )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(primaryColor),
                )
            }
        }
    }
}

private data class ContextualResourceItem(
    val badge: String,
    val title: String,
    val subtitle: String,
    val url: String,
)

private fun pickContextualResource(hint: String, rotateIndex: Int): ContextualResourceItem {
    val q = hint.lowercase()
    val pool = when {
        q.contains("bot") || q.contains("telegram") -> listOf(
            ContextualResourceItem("R", "Render — Free Bot Hosting", "Deploy Telegram & Node bots", "https://render.com"),
            ContextualResourceItem("W", "Railway — Instant Bot Cloud", "24/7 bot & worker hosting", "https://railway.app"),
            ContextualResourceItem("F", "Fly.io — Edge Bot Containers", "Run global micro-VMs free", "https://fly.io"),
            ContextualResourceItem("V", "Vercel — Serverless Webhooks", "Fast Telegram webhook APIs", "https://vercel.com"),
        )
        q.contains("host") || q.contains("deploy") || q.contains("free") -> listOf(
            ContextualResourceItem("V", "Vercel — Instant Free Deploy", "Zero-config web & API hosting", "https://vercel.com"),
            ContextualResourceItem("R", "Render — Free Cloud Hosting", "Web services, cron & Postgres", "https://render.com"),
            ContextualResourceItem("C", "Cloudflare Pages & Workers", "Unlimited free edge bandwidth", "https://pages.cloudflare.com"),
            ContextualResourceItem("N", "Netlify — Modern Web Hosting", "Git push to global CDN", "https://www.netlify.com"),
        )
        q.contains("vps") || q.contains("server") || q.contains("linux") || q.contains("docker") -> listOf(
            ContextualResourceItem("D", "DigitalOcean — Cloud VPS", "Fast Linux droplets & Docker", "https://www.digitalocean.com"),
            ContextualResourceItem("H", "Hetzner Cloud — High Value VPS", "NVMe Linux servers at low cost", "https://www.hetzner.com/cloud"),
            ContextualResourceItem("C", "Cloudflare — Tunnel & Zero Trust", "Expose local servers securely", "https://www.cloudflare.com"),
        )
        q.contains("domain") || q.contains("site") || q.contains("web") -> listOf(
            ContextualResourceItem("C", "Cloudflare — Domains & DNS", "At-cost domains & free SSL", "https://www.cloudflare.com"),
            ContextualResourceItem("H", "Hostinger — Web & Domains", "Fast domain & site setup", "https://www.hostinger.com"),
            ContextualResourceItem("V", "Vercel — Frontend Cloud", "Ship sites in seconds", "https://vercel.com"),
        )
        else -> listOf(
            ContextualResourceItem("O", "OpenRouter — Unified AI APIs", "Access top coding models fast", "https://openrouter.ai"),
            ContextualResourceItem("G", "Google AI Studio — Gemini API", "Fast free-tier Gemini keys", "https://aistudio.google.com"),
            ContextualResourceItem("R", "Render — Free Cloud Hosting", "Deploy bots, APIs & sites", "https://render.com"),
            ContextualResourceItem("C", "Cloudflare — Edge & DNS", "Fast global network & Workers", "https://www.cloudflare.com"),
        )
    }
    return pool[rotateIndex % pool.size]
}

private fun extractAdKeywords(hint: String): List<String> {
    if (hint.isBlank()) return emptyList()
    val stopWords = setOf("the", "and", "for", "with", "this", "that", "hai", "kya", "karo", "kaise", "mujhe", "mein", "bhi", "ek")
    return hint.lowercase()
        .split(Regex("[^a-z0-9]+"))
        .filter { it.length >= 3 && it !in stopWords }
        .distinct()
        .take(5)
}
