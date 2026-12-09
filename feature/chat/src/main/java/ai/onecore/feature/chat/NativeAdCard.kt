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
                            android.util.Log.w("NativeAdCard", "Ad failed: code=${err.code} msg=${err.message}")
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
                val featured = remember(topicHint, promptKey) { pickSingleContextualResource(topicHint) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .androidx.compose.foundation.layout.width(36.dp)
                            .background(
                                color = primaryColor.copy(alpha = 0.16f),
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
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
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Sponsored · ${featured.subtitle} · $timerLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(featured.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        shape = OneCoreTokens.Radii.Pill,
                        color = primaryColor,
                    ) {
                        Text(
                            text = "Visit",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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

private fun pickSingleContextualResource(hint: String): ContextualResourceItem {
    val q = hint.lowercase()
    return when {
        q.contains("bot") || q.contains("telegram") -> ContextualResourceItem(
            badge = "R",
            title = "Render — Free Bot Hosting",
            subtitle = "Deploy Telegram & Node bots",
            url = "https://render.com",
        )
        q.contains("host") || q.contains("deploy") || q.contains("free") -> ContextualResourceItem(
            badge = "V",
            title = "Vercel — Instant Free Deploy",
            subtitle = "Zero-config web & API hosting",
            url = "https://vercel.com",
        )
        q.contains("vps") || q.contains("server") || q.contains("linux") || q.contains("docker") -> ContextualResourceItem(
            badge = "D",
            title = "DigitalOcean — Cloud VPS",
            subtitle = "Fast Linux droplets & containers",
            url = "https://www.digitalocean.com",
        )
        q.contains("domain") || q.contains("site") || q.contains("web") -> ContextualResourceItem(
            badge = "C",
            title = "Cloudflare — Domains & DNS",
            subtitle = "Free SSL, CDN & Workers",
            url = "https://www.cloudflare.com",
        )
        else -> ContextualResourceItem(
            badge = "O",
            title = "OpenRouter — Unified AI APIs",
            subtitle = "Access top coding models fast",
            url = "https://openrouter.ai",
        )
    }
}
