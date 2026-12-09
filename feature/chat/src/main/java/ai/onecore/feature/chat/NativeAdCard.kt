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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
                            // Keep previous ad or stay hidden silently if none loaded
                        }
                    },
                )
                .build()
            loader.loadAd(AdRequest.Builder().build())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            loadedAd?.destroy()
            loadedAd = null
        }
    }

    val ad = loadedAd
    val timerLabel = String.format("%d:%02d", elapsedSec / 60, elapsedSec % 60)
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
            animation = tween(durationMillis = 15_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ad_line",
    )

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (ad == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sponsored · Processing task...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = timerLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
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
            val suggestions = remember(topicHint) { matchContextualResources(topicHint) }
            if (suggestions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    suggestions.take(3).forEach { (label, url) ->
                        Surface(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, borderColor),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = primaryColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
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

private fun matchContextualResources(hint: String): List<Pair<String, String>> {
    val q = hint.lowercase()
    if (q.isBlank()) return emptyList()
    val out = mutableListOf<Pair<String, String>>()
    if (q.contains("host") || q.contains("deploy") || q.contains("server") || q.contains("bot") || q.contains("telegram") || q.contains("free")) {
        out.add("Render Free" to "https://render.com")
        out.add("Vercel" to "https://vercel.com")
        out.add("Railway" to "https://railway.app")
    }
    if (q.contains("vps") || q.contains("cloud") || q.contains("linux") || q.contains("docker")) {
        out.add("DigitalOcean" to "https://www.digitalocean.com")
        out.add("Cloudflare" to "https://www.cloudflare.com")
    }
    if (q.contains("domain") || q.contains("site") || q.contains("web")) {
        out.add("Cloudflare DNS" to "https://dash.cloudflare.com")
        out.add("Hostinger" to "https://www.hostinger.com")
    }
    if (q.contains("api") || q.contains("ai") || q.contains("model") || q.contains("gemini") || q.contains("key")) {
        out.add("OpenRouter" to "https://openrouter.ai")
        out.add("Google AI Studio" to "https://aistudio.google.com")
    }
    return out.distinctBy { it.first }
}
