package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener
import com.startapp.sdk.ads.nativead.NativeAdDetails
import com.startapp.sdk.ads.nativead.NativeAdPreferences
import com.startapp.sdk.ads.nativead.StartAppNativeAd
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.random.Random

private val faviconCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
internal fun NativeAdCard(
    adUnitId: String,
    promptKey: String,
    adMobBannerUnitId: String = "",
    topicHint: String = "",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var adMobNative by remember(adUnitId, promptKey) { mutableStateOf<NativeAd?>(null) }
    var bannerSource by remember(adUnitId, promptKey) { mutableIntStateOf(0) } // 0 = AdMob, 1 = Start.io
    var loadedAd by remember { mutableStateOf<NativeAdDetails?>(null) }
    var useBannerFallback by remember(adUnitId, promptKey) { mutableStateOf(false) }
    var bannerReady by remember(adUnitId, promptKey) { mutableStateOf(false) }
    var bannerFailed by remember(adUnitId, promptKey) { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var elapsedSec by remember(promptKey) { mutableIntStateOf(0) }

    LaunchedEffect(promptKey) {
        while (true) {
            delay(1_000L)
            elapsedSec++
        }
    }

    LaunchedEffect(promptKey) {
        while (true) {
            delay(60_000L)
            refreshTick++
        }
    }

    LaunchedEffect(adUnitId, promptKey, refreshTick) {
        if (adUnitId.isBlank()) return@LaunchedEffect
        // Retry the banner as well after a NO FILL, otherwise one failure hides the ad forever.
        bannerFailed = false
        bannerSource = 0
        useBannerFallback = false

        // 1) AdMob native is the primary network.
        val adMobFilled = withTimeoutOrNull(7_000L) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    val loader = AdLoader.Builder(context, adUnitId)
                        .forNativeAd { native ->
                            adMobNative?.destroy()
                            adMobNative = native
                            android.util.Log.i("OneCoreAds", "AdMob native filled: ${native.headline}")
                            if (cont.isActive) cont.resume(true)
                        }
                        .withAdListener(object : AdListener() {
                            override fun onAdFailedToLoad(error: LoadAdError) {
                                android.util.Log.w("OneCoreAds", "AdMob native NO FILL: ${error.message} -> Start.io")
                                if (cont.isActive) cont.resume(false)
                            }
                        })
                        .build()
                    loader.loadAd(AdRequest.Builder().build())
                }.onFailure {
                    android.util.Log.e("OneCoreAds", "AdMob native request failed", it)
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false
        if (adMobFilled) return@LaunchedEffect

        // 2) Start.io native fallback.
        runCatching {
            val nativeAd = StartAppNativeAd(context)
            val prefs = NativeAdPreferences().apply {
                adsNumber = 1
                isAutoBitmapDownload = true
            }
            nativeAd.loadAd(
                prefs,
                object : AdEventListener {
                    override fun onReceiveAd(ad: Ad) {
                        val first = nativeAd.nativeAds?.firstOrNull()
                        if (first != null) {
                            loadedAd?.unregisterView()
                            loadedAd = first
                            useBannerFallback = false
                            android.util.Log.i("OneCoreAds", "Native ad filled: ${first.title}")
                        } else {
                            android.util.Log.w("OneCoreAds", "Native callback with no ads (NO FILL), trying banner")
                            useBannerFallback = true
                        }
                    }

                    override fun onFailedToReceiveAd(ad: Ad?) {
                        android.util.Log.w("OneCoreAds", "Native NO FILL: ${ad?.errorMessage}")
                        useBannerFallback = true
                    }
                },
            )
        }.onFailure {
            android.util.Log.e("OneCoreAds", "Native load request failed", it)
            useBannerFallback = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            loadedAd?.unregisterView()
            loadedAd = null
            adMobNative?.destroy()
            adMobNative = null
        }
    }

    val ad = loadedAd
    val adMob = adMobNative
    val cycleSec = 12
    val remainingSec = cycleSec - (elapsedSec % cycleSec)
    val rotateIndex = elapsedSec / cycleSec

    // Shuffled once per promptKey so rotation is always random & fresh, never a fixed sequence
    val shuffledPool = remember(promptKey, topicHint) {
        buildContextualPool(topicHint).shuffled(Random(System.nanoTime()))
    }
    val featured = shuffledPool[rotateIndex % shuffledPool.size]

    var iconBitmap by remember(featured.domain) { mutableStateOf(faviconCache[featured.domain]) }
    LaunchedEffect(featured.domain) {
        if (iconBitmap == null) {
            val bmp = withContext(Dispatchers.IO) { fetchFavicon(featured.domain) }
            if (bmp != null) {
                faviconCache[featured.domain] = bmp
                iconBitmap = bmp
            }
        }
    }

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

    val showBanner = adMob == null && ad == null && useBannerFallback && !bannerFailed
    val bannerWidthDp = minOf(320, (configuration.screenWidthDp - 48).coerceAtLeast(280))

    Surface(
        onClick = {
            if (adMob == null && ad == null && !bannerReady) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(featured.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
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
        Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            // Smooth full-card expiry sweep fill across the entire card
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(primaryColor.copy(alpha = 0.09f)),
            )
            Column(modifier = Modifier.fillMaxWidth()) {
            if (adMob != null) {
                key("admob-native", promptKey) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth(),
                        factory = { ctx ->
                            buildAdMobNativeView(ctx, surfaceColor, onSurfaceColor, mutedColor, primaryArgb, onPrimaryArgb)
                        },
                        update = { view ->
                            bindAdMobNativeView(view, adMob)
                        },
                    )
                }
            } else if (ad == null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!bannerReady) {
                        AnimatedContent(
                            targetState = featured,
                            transitionSpec = {
                                (fadeIn(tween(300)) + slideInVertically { it / 3 })
                                    .togetherWith(fadeOut(tween(200)) + slideOutVertically { -it / 3 })
                            },
                            label = "ad_rotate",
                        ) { item ->
                            val currentBmp = faviconCache[item.domain] ?: iconBitmap
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (currentBmp != null) {
                                    Image(
                                        bitmap = currentBmp,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(MaterialTheme.colorScheme.surface),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .background(
                                                color = primaryColor.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(9.dp),
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = item.badge,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = primaryColor,
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "Suggested · ${item.subtitle} · ${remainingSec}s",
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
                        }
                    }

                    if (showBanner) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .alpha(if (bannerReady) 1f else 0f),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bannerSource == 0 && adMobBannerUnitId.isNotBlank()) {
                                key("admob-banner", adMobBannerUnitId, promptKey) {
                                    AndroidView(
                                        modifier = Modifier.fillMaxWidth(),
                                        factory = { ctx ->
                                            val bannerWidth = minOf(320, (configuration.screenWidthDp - 32).coerceAtLeast(220))
                                            AdView(ctx).apply {
                                                this.adUnitId = adMobBannerUnitId
                                                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(ctx, bannerWidth))
                                                adListener = object : AdListener() {
                                                    override fun onAdLoaded() {
                                                        bannerReady = true
                                                        bannerFailed = false
                                                        android.util.Log.i("OneCoreAds", "AdMob banner filled")
                                                    }

                                                    override fun onAdFailedToLoad(error: LoadAdError) {
                                                        android.util.Log.w("OneCoreAds", "AdMob banner NO FILL: ${error.message} -> Start.io")
                                                        bannerReady = false
                                                        bannerSource = 1
                                                    }

                                                    override fun onAdImpression() {
                                                        android.util.Log.i("OneCoreAds", "AdMob banner impression recorded")
                                                    }

                                                    override fun onAdClicked() {
                                                        android.util.Log.i("OneCoreAds", "AdMob banner click recorded")
                                                    }
                                                }
                                                loadAd(AdRequest.Builder().build())
                                            }
                                        },
                                    )
                                }
                            } else {
                                key(adUnitId, promptKey) {
                                    AndroidView(
                                        modifier = Modifier.fillMaxWidth(),
                                        factory = { ctx ->
                                            val container = FrameLayout(ctx).apply {
                                                layoutParams = ViewGroup.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                )
                                            }
                                            val banner = Banner(
                                                ctx,
                                                object : BannerListener {
                                                    override fun onReceiveAd(view: View?) {
                                                        bannerReady = true
                                                        bannerFailed = false
                                                        android.util.Log.i("OneCoreAds", "Start.io banner filled")
                                                    }

                                                    override fun onFailedToReceiveAd(view: View?) {
                                                        android.util.Log.w("OneCoreAds", "Start.io banner NO FILL (showing suggested card)")
                                                        bannerReady = false
                                                        bannerFailed = true
                                                    }

                                                    override fun onImpression(view: View?) {
                                                        android.util.Log.i("OneCoreAds", "Start.io banner impression recorded")
                                                    }

                                                    override fun onClick(view: View?) {
                                                        android.util.Log.i("OneCoreAds", "Start.io banner click recorded")
                                                    }
                                                },
                                            )
                                            val density = ctx.resources.displayMetrics.density
                                            val lp = FrameLayout.LayoutParams(
                                                (bannerWidthDp * density).toInt(),
                                                (50 * density).toInt(),
                                                Gravity.CENTER,
                                            )
                                            container.addView(banner, lp)
                                            banner.loadAd(bannerWidthDp, 50)
                                            container
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { ctx ->
                        val density = ctx.resources.displayMetrics.density
                        fun dp(v: Int) = (v * density).toInt()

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
                        row.tag = Triple(iconView, Pair(headlineView, subView), ctaView)
                        row
                    },
                    update = { row ->
                        @Suppress("UNCHECKED_CAST")
                        val views = row.tag as? Triple<ImageView, Pair<TextView, TextView>, TextView>
                        val iconView = views?.first
                        val headlineView = views?.second?.first
                        val subView = views?.second?.second
                        val ctaView = views?.third

                        headlineView?.apply {
                            text = ad.title?.takeIf { it.isNotBlank() } ?: "Sponsored"
                            setTextColor(onSurfaceColor)
                        }
                        subView?.apply {
                            val sub = ad.description?.takeIf { it.isNotBlank() } ?: ad.category.orEmpty()
                            text = if (sub.isNotBlank()) "Ad · $sub" else "Ad"
                            setTextColor(mutedColor)
                        }
                        iconView?.apply {
                            val bmp = ad.imageBitmap ?: ad.secondaryImageBitmap
                            if (bmp != null) {
                                setImageBitmap(bmp)
                                visibility = android.view.View.VISIBLE
                            } else {
                                visibility = android.view.View.GONE
                            }
                        }
                        ctaView?.apply {
                            text = ad.callToAction?.takeIf { it.isNotBlank() } ?: "Open"
                            setTextColor(onPrimaryArgb)
                            background = GradientDrawable().apply {
                                cornerRadius = 999f
                                setColor(primaryArgb)
                            }
                        }
                        val clickable = listOfNotNull<android.view.View>(row, ctaView)
                        ad.registerViewForInteraction(row, clickable)
                    },
                )
            }
            }
        }
    }
}

private fun buildAdMobNativeView(
    ctx: android.content.Context,
    surfaceColor: Int,
    onSurfaceColor: Int,
    mutedColor: Int,
    primaryColor: Int,
    onPrimaryColor: Int,
): NativeAdView {
    val density = ctx.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val nativeAdView = NativeAdView(ctx)

    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    val thumb = FrameLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) }
        background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(surfaceColor)
        }
        clipToOutline = true
    }
    val mediaView = MediaView(ctx).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
        setImageScaleType(ImageView.ScaleType.CENTER_CROP)
    }
    thumb.addView(mediaView)

    val textCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        }
    }

    val headline = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(onSurfaceColor)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    val body = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(mutedColor)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    val advertiser = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        setTextColor(mutedColor)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }

    val cta = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(onPrimaryColor)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(primaryColor)
        }
    }

    textCol.addView(headline)
    textCol.addView(body)
    textCol.addView(advertiser)
    row.addView(thumb)
    row.addView(textCol)
    row.addView(cta)

    nativeAdView.addView(row)
    nativeAdView.headlineView = headline
    nativeAdView.bodyView = body
    nativeAdView.advertiserView = advertiser
    nativeAdView.callToActionView = cta
    nativeAdView.mediaView = mediaView
    return nativeAdView
}

private fun bindAdMobNativeView(view: View, ad: NativeAd) {
    val nativeAdView = view as? NativeAdView ?: return
    (nativeAdView.headlineView as? TextView)?.text = ad.headline
    (nativeAdView.bodyView as? TextView)?.apply {
        val detail = ad.body?.takeIf { it.isNotBlank() }
            ?: ad.advertiser?.takeIf { it.isNotBlank() }
            ?: "Sponsored"
        text = "Ad · $detail"
    }
    (nativeAdView.advertiserView as? TextView)?.apply {
        val name = ad.advertiser?.takeIf { it.isNotBlank() }
        text = name.orEmpty()
        visibility = if (name == null) View.GONE else View.VISIBLE
    }
    (nativeAdView.callToActionView as? TextView)?.apply {
        val label = ad.callToAction?.takeIf { it.isNotBlank() }
        text = label ?: "Open"
        visibility = if (label == null) View.GONE else View.VISIBLE
    }
    runCatching { nativeAdView.setNativeAd(ad) }
}

private data class ContextualResourceItem(
    val badge: String,
    val domain: String,
    val title: String,
    val subtitle: String,
    val url: String,
)

private fun fetchFavicon(domain: String): ImageBitmap? = runCatching {
    val conn = (URL("https://www.google.com/s2/favicons?domain=$domain&sz=128").openConnection() as HttpURLConnection).apply {
        connectTimeout = 5000
        readTimeout = 5000
    }
    if (conn.responseCode !in 200..299) return null
    val bytes = conn.inputStream.use { it.readBytes() }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

private fun buildContextualPool(hint: String): List<ContextualResourceItem> {
    val q = hint.lowercase()
    val hostingPool = listOf(
        ContextualResourceItem("R", "render.com", "Render — Cloud Hosting", "Deploy bots, APIs & web services", "https://render.com"),
        ContextualResourceItem("W", "railway.app", "Railway — Instant Cloud", "24/7 bots, workers & Postgres", "https://railway.app"),
        ContextualResourceItem("F", "fly.io", "Fly.io — Global Edge VMs", "Run Docker & bots close to users", "https://fly.io"),
        ContextualResourceItem("V", "vercel.com", "Vercel — Frontend & APIs", "Zero-config instant deployments", "https://vercel.com"),
        ContextualResourceItem("N", "netlify.com", "Netlify — Modern Web Cloud", "Git push to global edge CDN", "https://www.netlify.com"),
        ContextualResourceItem("K", "koyeb.com", "Koyeb — Serverless MicroVMs", "Global edge containers & bots", "https://www.koyeb.com"),
        ContextualResourceItem("D", "deno.com", "Deno Deploy — Edge JS/TS", "Zero-config webhook & bot runtime", "https://deno.com/deploy"),
        ContextualResourceItem("Z", "zeabur.com", "Zeabur — 1-Click Cloud", "Deploy full-stack apps & bots fast", "https://zeabur.com"),
        ContextualResourceItem("O", "northflank.com", "Northflank — Dev Containers", "Scalable microservices & CI/CD", "https://northflank.com"),
        ContextualResourceItem("C", "coolify.io", "Coolify — Self-Host PaaS", "Open-source Heroku & Vercel alt", "https://coolify.io"),
    )
    val vpsPool = listOf(
        ContextualResourceItem("D", "digitalocean.com", "DigitalOcean — Cloud VPS", "Fast Linux droplets & containers", "https://www.digitalocean.com"),
        ContextualResourceItem("H", "hetzner.com", "Hetzner Cloud — NVMe VPS", "High-performance European servers", "https://www.hetzner.com/cloud"),
        ContextualResourceItem("C", "cloudflare.com", "Cloudflare — Edge & Tunnels", "Free SSL, DNS & Zero Trust", "https://www.cloudflare.com"),
        ContextualResourceItem("V", "vultr.com", "Vultr — Global Cloud GPU/VPS", "32+ locations & bare metal", "https://www.vultr.com"),
        ContextualResourceItem("L", "linode.com", "Akamai Linode — Cloud Linux", "Reliable developer VMs & K8s", "https://www.linode.com"),
        ContextualResourceItem("N", "ngrok.com", "ngrok — Instant Secure Tunnels", "Expose localhost webhooks fast", "https://ngrok.com"),
    )
    val dbPool = listOf(
        ContextualResourceItem("S", "supabase.com", "Supabase — Open Postgres", "Auth, realtime DB & edge functions", "https://supabase.com"),
        ContextualResourceItem("F", "firebase.google.com", "Firebase — App Backend", "Realtime DB, Auth & Cloud Messaging", "https://firebase.google.com"),
        ContextualResourceItem("M", "mongodb.com", "MongoDB Atlas — Cloud DB", "Free-tier NoSQL clusters", "https://www.mongodb.com"),
        ContextualResourceItem("N", "neon.tech", "Neon — Serverless Postgres", "Instant branching & free tier", "https://neon.tech"),
        ContextualResourceItem("T", "turso.tech", "Turso — Edge SQLite DB", "Ultra-low latency libSQL replicas", "https://turso.tech"),
        ContextualResourceItem("U", "upstash.com", "Upstash — Serverless Redis", "Per-request Redis, Kafka & QStash", "https://upstash.com"),
        ContextualResourceItem("C", "convex.dev", "Convex — Reactive Backend", "TypeScript realtime DB & functions", "https://www.convex.dev"),
        ContextualResourceItem("A", "appwrite.io", "Appwrite — Open BaaS", "Auth, databases, storage & functions", "https://appwrite.io"),
        ContextualResourceItem("Q", "qdrant.tech", "Qdrant — Vector Database", "High-speed semantic & RAG search", "https://qdrant.tech"),
        ContextualResourceItem("P", "pinecone.io", "Pinecone — Vector Cloud", "Managed embeddings & RAG index", "https://www.pinecone.io"),
    )
    val domainPool = listOf(
        ContextualResourceItem("C", "cloudflare.com", "Cloudflare Registrar", "At-cost domains & free DNS", "https://www.cloudflare.com"),
        ContextualResourceItem("H", "hostinger.com", "Hostinger — Web & Domains", "Affordable domains & hosting", "https://www.hostinger.com"),
        ContextualResourceItem("N", "namecheap.com", "Namecheap — Domain Names", "Fast domain search & SSL", "https://www.namecheap.com"),
        ContextualResourceItem("P", "porkbun.com", "Porkbun — Low-Cost Domains", "Clean UI, free WHOIS & SSL", "https://porkbun.com"),
        ContextualResourceItem("B", "bunny.net", "Bunny.net — Global Edge CDN", "Fast storage, DNS & video stream", "https://bunny.net"),
    )
    val aiApiPool = listOf(
        ContextualResourceItem("O", "openrouter.ai", "OpenRouter — Unified AI API", "300+ models via one API key", "https://openrouter.ai"),
        ContextualResourceItem("G", "aistudio.google.com", "Google AI Studio — Gemini", "Fast free-tier Gemini API keys", "https://aistudio.google.com"),
        ContextualResourceItem("A", "console.anthropic.com", "Anthropic — Claude API", "High-reasoning coding & agent APIs", "https://console.anthropic.com"),
        ContextualResourceItem("P", "platform.openai.com", "OpenAI — GPT & Realtime API", "Speech, vision & reasoning APIs", "https://platform.openai.com"),
        ContextualResourceItem("Q", "groq.com", "Groq Cloud — Ultra-Fast LPU", "Sub-second Llama & Whisper APIs", "https://groq.com"),
        ContextualResourceItem("D", "platform.deepseek.com", "DeepSeek API — Coding & R1", "Ultra-low-cost reasoning & code", "https://platform.deepseek.com"),
        ContextualResourceItem("M", "console.mistral.ai", "Mistral AI — La Plateforme", "Fast Codestral & open-weight APIs", "https://console.mistral.ai"),
        ContextualResourceItem("F", "fireworks.ai", "Fireworks AI — Fast Inference", "Low-latency Llama, Qwen & Flux", "https://fireworks.ai"),
        ContextualResourceItem("C", "cerebras.ai", "Cerebras Inference — 2000 tok/s", "Wafer-scale instant LLM speeds", "https://cerebras.ai"),
        ContextualResourceItem("X", "perplexity.ai", "Perplexity Sonar API", "Real-time web-grounded search AI", "https://www.perplexity.ai/hub/blog/introducing-the-sonar-api"),
        ContextualResourceItem("R", "replicate.com", "Replicate — Run AI Models", "Image, video & audio APIs in 1 line", "https://replicate.com"),
        ContextualResourceItem("L", "fal.ai", "Fal.ai — Generative Media API", "Fastest Flux image & video inference", "https://fal.ai"),
        ContextualResourceItem("E", "elevenlabs.io", "ElevenLabs — Voice AI", "Lifelike multilingual TTS & cloning", "https://elevenlabs.io"),
        ContextualResourceItem("G", "deepgram.com", "Deepgram — Voice & STT API", "Sub-300ms speech-to-text & agent", "https://deepgram.com"),
        ContextualResourceItem("H", "huggingface.co", "Hugging Face Inference", "Thousands of open AI endpoints", "https://huggingface.co"),
        ContextualResourceItem("T", "together.ai", "Together AI — Open Models", "Fast open-source inference & fine-tune", "https://www.together.ai"),
        ContextualResourceItem("M", "modal.com", "Modal — Serverless GPUs", "Run Python & AI workloads in seconds", "https://modal.com"),
        ContextualResourceItem("R", "runpod.io", "RunPod — Cloud GPU Pods", "Affordable H100/A100 & serverless", "https://www.runpod.io"),
        ContextualResourceItem("C", "cloudflare.com", "Cloudflare Workers AI", "Run serverless AI at the edge", "https://developers.cloudflare.com/workers-ai"),
        ContextualResourceItem("I", "inngest.com", "Inngest — Durable AI Workflows", "Background agent queues & retries", "https://www.inngest.com"),
    )

    val matched = mutableListOf<ContextualResourceItem>()
    if (q == "free_tokens_limit") {
        return aiApiPool
    }
    if (listOf("bot", "telegram", "discord", "host", "deploy", "free").any { q.contains(it) }) {
        matched.addAll(hostingPool)
    }
    if (listOf("vps", "server", "linux", "docker", "ubuntu", "tunnel").any { q.contains(it) }) {
        matched.addAll(vpsPool)
    }
    if (listOf("db", "database", "firebase", "supabase", "mongo", "sql", "postgres", "vector", "rag").any { q.contains(it) }) {
        matched.addAll(dbPool)
    }
    if (listOf("domain", "site", "web", "dns", "cdn").any { q.contains(it) }) {
        matched.addAll(domainPool)
    }
    return if (matched.isNotEmpty()) matched.distinctBy { it.title } else aiApiPool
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
