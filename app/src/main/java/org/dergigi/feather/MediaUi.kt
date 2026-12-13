@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.dergigi.feather

import androidx.compose.ui.res.stringResource

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.size.Dimension
import coil3.size.Size
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.vitorpamplona.quartz.nip01Core.core.Event
import kotlinx.coroutines.*


data class MediaEnvironment(val resources: MediaStore.Resources?, val active: Boolean, val playback: VisibleVideos?, internal val audio: AudioPlayback? = null)
val LocalMedia = staticCompositionLocalOf { MediaEnvironment(null, false, null) }

@Composable
fun MediaHost(store: MediaStore, reading: Boolean, content: @Composable () -> Unit) {
    val resources by store.resources.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val galleryVisible = LocalGalleryVisible.current
    val active = reading && lifecycleState.isAtLeast(Lifecycle.State.STARTED) && !galleryVisible
    val context = LocalContext.current
    val photoLayout by (context.applicationContext as FeatherApplication).photoLayout.layout.collectAsStateWithLifecycle()
    val playback = remember(resources, reading) { resources?.takeIf { reading }?.let { VisibleVideos(context, it) } }
    val audio = (context.applicationContext as FeatherApplication).audio
    DisposableEffect(playback, audio, lifecycle, galleryVisible) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { playback?.enabled(false, keepSelected = !galleryVisible && audio?.requested != true); store.background() }
            if (event == Lifecycle.Event.ON_START) playback?.enabled(!galleryVisible && audio?.requested != true)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(playback) {
        playback?.observeBatterySaver()
        onDispose { playback?.close() }
    }
    val audioRequested = audio?.requested == true
    SideEffect { playback?.enabled(active && !audioRequested, keepSelected = !lifecycleState.isAtLeast(Lifecycle.State.STARTED) && !galleryVisible && !audioRequested) }
    CompositionLocalProvider(LocalMedia provides MediaEnvironment(resources, active, playback, audio), LocalPhotoLayout provides photoLayout) {
        content()
        playback?.fullscreenPlayer?.let { FullscreenVideo(it) }
    }
}

@Composable
fun RemoteImage(url: String?, modifier: Modifier, description: String? = null, crop: Boolean = true, avatar: Boolean = false, widthPx: Int? = null, fillWidth: Boolean = false, onFailure: (() -> Unit)? = null, onImageSize: ((Int, Int) -> Unit)? = null) {
    val media = LocalMedia.current
    val context = LocalContext.current
    val safeUrl = remember(url) { MediaContent.mediaUrl(url) }
    val loader = media.resources?.images ?: return
    if (safeUrl == null) return
    val week = if (avatar) System.currentTimeMillis() / (7 * 24 * 60 * 60 * 1000L) else 0L
    var retries by remember(safeUrl, media.active) { mutableIntStateOf(0) }
    var failed by remember(safeUrl, media.active) { mutableStateOf(false) }
    LaunchedEffect(failed, media.active, retries) {
        if (failed && media.active && retries < 2) { delay(if (retries == 0) 1_000 else 4_000); failed = false; retries++ }
    }
    val request = remember(safeUrl, media.active, week, retries, widthPx) {
        ImageRequest.Builder(context).data(safeUrl)
            .diskCacheKey(if (avatar) "$safeUrl:avatar:$week" else safeUrl)
            .networkCachePolicy(if (media.active) CachePolicy.ENABLED else CachePolicy.DISABLED)
            .apply { widthPx?.let { size(Size(Dimension(it.coerceAtLeast(1)), Dimension.Undefined)) } }
            .build()
    }
    val thumbnails = media.resources?.thumbnails
    val cachedAvatar by produceState<android.graphics.Bitmap?>(null, safeUrl, avatar, week, thumbnails) {
        value = null
        if (avatar) value = thumbnails?.cachedPlaceholder(safeUrl, week)
    }
    var decoded by remember(safeUrl) { mutableStateOf<coil3.Image?>(null) }
    val retainedAvatar = if (avatar) (decoded as? coil3.BitmapImage)?.bitmap ?: cachedAvatar else null
    val avatarPlaceholder = remember(retainedAvatar) { retainedAvatar?.let { BitmapPainter(it.asImageBitmap()) } }
    var visible by remember(safeUrl) { mutableStateOf(false) }
    val view = LocalView.current
    ImageAnimation(decoded, visible && media.active && media.playback?.fullscreen != true)
    key(safeUrl, media.active, retries) {
        AsyncImage(model = request, imageLoader = loader, contentDescription = description,
            placeholder = avatarPlaceholder, error = avatarPlaceholder, modifier = modifier.onGloballyPositioned {
                val bounds = it.boundsInWindow()
                visible = bounds.bottom > 0 && bounds.top < view.height && bounds.right > 0 && bounds.left < view.width
            },
            onError = { failed = true; onFailure?.invoke() }, onSuccess = {
                failed = false
                decoded = it.result.image
                onImageSize?.invoke(it.result.image.width, it.result.image.height)
            },
            contentScale = when { fillWidth -> ContentScale.FillWidth; crop -> ContentScale.Crop; else -> ContentScale.Fit })
    }
}

@Composable
fun NoteMedia(note: Event, attachments: List<MediaContent.Attachment>, mediaKey: String = note.id) {
    val media = LocalMedia.current
    val openGallery = LocalOpenGallery.current
    val scope = rememberCoroutineScope()
    val videoRatios by VideoRatios.ratios.collectAsState()
    val images = remember(attachments) { attachments.filter { it.kind == MediaContent.Kind.IMAGE } }
    val carousel = LocalPhotoLayout.current == PhotoLayout.CAROUSEL
    val onOpenImage: (MediaContent.Attachment) -> Unit = { attachment ->
        scope.launch {
            // Compact quotes display one preview, but still open the note's complete gallery.
            val gallery = withContext(Dispatchers.Default) {
                MediaContent.attachments(note, limit = 32).filter { it.kind == MediaContent.Kind.IMAGE }.map { it.url }
            }
            openGallery(gallery, gallery.indexOf(attachment.url).coerceAtLeast(0), note)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        attachments.forEach { attachment ->
            if (attachment.kind == MediaContent.Kind.IMAGE) {
                if (!carousel) key(attachment.url) {
                    InlineImage(attachment) { onOpenImage(attachment) }
                } else if (attachment == images.firstOrNull()) key("$mediaKey:images") {
                    if (images.size > 1) InlineImageCarousel(note.id, images, onOpenImage)
                    else InlineImage(attachment) { onOpenImage(attachment) }
                }
                return@forEach
            }
            key(attachment.url) {
                val identity = "$mediaKey:${attachment.url}"
                if (attachment.kind == MediaContent.Kind.AUDIO) {
                    AudioPlayerContent("audio:${note.id}:${attachment.url}",
                        AudioInfo(attachment.url, attachment.mime, null, "", null, 0L, emptyList()),
                        compact = true, author = FeatherRepository.shortKey(note.pubKey), sourceNote = note)
                } else {
                val videos = media.playback
                val playback = videos?.clip(identity)
                DisposableEffect(identity, videos) { onDispose { videos?.remove(identity) } }
                Box(Modifier.fillMaxWidth().aspectRatio(videoRatios[attachment.url] ?: attachment.ratio).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                    .onGloballyPositioned { coordinates ->
                        if (attachment.kind == MediaContent.Kind.VIDEO) videos?.report(identity, attachment.url, coordinates.boundsInWindow(), coordinates.size.height.toFloat(), attachment.mime, note, attachment.preview)
                    }) {
                        attachment.preview?.let { RemoteImage(it, Modifier.fillMaxSize(), attachment.alt ?: "Video preview") }
                        if (playback != null && playback.player != null) key(playback) {
                            var feedback by remember(identity) { mutableStateOf<VideoFeedback?>(null) }
                            var feedbackTick by remember(identity) { mutableIntStateOf(0) }
                            var controlsVisible by remember(identity) { mutableStateOf(false) }
                            LaunchedEffect(feedbackTick) { delay(900); feedback = null }
                            AndroidView(factory = { GestureVideoView(it, playback, false) { value -> feedback = value; feedbackTick++ }.apply {
                                layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                                setFullscreenButtonClickListener { isFullscreen -> if (isFullscreen) playback.enterFullscreen() }
                                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility -> controlsVisible = visibility == android.view.View.VISIBLE })
                            } },
                                modifier = Modifier.fillMaxSize(),
                                onRelease = playback::unbindInline,
                                update = playback::bindInline)
                            VideoGestureFeedback(feedback, Modifier.align(Alignment.Center))
                            if (!controlsVisible) IconButton(onClick = playback::enterFullscreen, modifier = Modifier.align(Alignment.BottomEnd)) {
                                Icon(painterResource(R.drawable.fullscreen), stringResource(R.string.ui_fullscreen_video), tint = Color.White)
                            }
                            IconButton(onClick = playback::toggleMute, modifier = Modifier.align(Alignment.TopEnd)) {
                                Icon(painterResource(if (playback.muted) R.drawable.volume_off else R.drawable.volume_up), if (playback.muted) stringResource(R.string.ui_unmute_video) else stringResource(R.string.ui_mute_video), tint = Color.White)
                            }
                        }
                }
                }
            }
        }
    }
}

// Swipes that reach either end belong to the images, not the surrounding feed-tab pager.
// Vertical scrolling and flings still pass through to the feed.
private val ImageCarouselScroll = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = Offset(available.x, 0f)
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}

@Composable
internal fun InlineImageCarousel(noteId: String, images: List<MediaContent.Attachment>, onOpen: (MediaContent.Attachment) -> Unit) {
    if (images.isEmpty()) return
    // Pager count can update before Compose replaces retained key/content callbacks.
    // All three must read the same snapshot, including during media-type discovery.
    val latestImages by rememberUpdatedState(images)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val initialUrl = LocalInitialGallerySelection.current?.takeIf { it.noteId == noteId }?.url
    val initialPage = images.indexOfFirst { it.url == initialUrl }
    val pager = rememberPagerState(initialPage = initialPage.coerceAtLeast(0), pageCount = { latestImages.size })
    var initialSelectionApplied by rememberSaveable(noteId, initialUrl) { mutableStateOf(false) }
    val gallerySelection = LocalGallerySelection.current
    val galleryPage = gallerySelection?.takeIf { it.noteId == noteId }
        ?.let { selection -> images.indexOfFirst { it.url == selection.url } } ?: -1
    SideEffect {
        // Match by source and URL: profile galleries can contain photos from several notes.
        // Apply during layout rather than launching a scroll that dismissal could cancel.
        if (galleryPage >= 0 && pager.currentPage != galleryPage) pager.requestScrollToPage(galleryPage)
        // Wait for attachment detection if necessary, then consume the navigation hint once.
        // Subsequent swipes and restored pager positions must remain under the reader's control.
        if (!initialSelectionApplied && initialPage >= 0) {
            if (galleryPage < 0 && pager.currentPage != initialPage) pager.requestScrollToPage(initialPage)
            initialSelectionApplied = true
        }
    }
    val ratios = remember(images) {
        mutableStateMapOf(*images.map { it.url to (ImageRatios.get(it.url) ?: it.ratio) }.toTypedArray())
    }
    val selected = images[pager.settledPage.coerceIn(images.indices)]
    val currentPage = pager.currentPage.coerceIn(images.indices)
    val pageDescription = stringResource(R.string.ui_image_page, currentPage + 1, images.size)
    val openLabel = stringResource(R.string.ui_open_image_gallery)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        // Keep the height steady during the swipe, then fit the selected image without cropping.
        val height by animateDpAsState(maxWidth / (ratios[selected.url] ?: selected.ratio), tween(180), label = "Carousel height")
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)) {
                HorizontalPager(state = pager, key = { latestImages.getOrNull(it)?.url ?: "pending-image-page:$noteId:$it" }, beyondViewportPageCount = 0,
                    modifier = Modifier.fillMaxSize().nestedScroll(ImageCarouselScroll)
                        .semantics { stateDescription = pageDescription }) { page ->
                    val attachment = latestImages.getOrNull(page) ?: return@HorizontalPager
                    RemoteImage(attachment.url,
                        Modifier.fillMaxSize().clickable(onClickLabel = openLabel) { latestOnOpen(attachment) },
                        attachment.alt ?: stringResource(R.string.ui_image_page, page + 1, images.size),
                        crop = false, widthPx = widthPx,
                        onImageSize = { width, imageHeight ->
                            ImageRatios.put(attachment.url, width, imageHeight)?.let { ratios[attachment.url] = it }
                        })
                }
            }
            // A bounded moving window keeps even a 32-image post's indicator small.
            val dotCount = minOf(images.size, 7)
            val firstDot = (currentPage - dotCount / 2).coerceIn(0, images.size - dotCount)
            Row(Modifier.padding(top = 8.dp).height(12.dp).clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically) {
                repeat(dotCount) { index ->
                    val page = firstDot + index
                    val selectedDot = page == currentPage
                    val continuation = (index == 0 && firstDot > 0) || (index == dotCount - 1 && page < images.lastIndex)
                    Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(when { selectedDot -> 8.dp; continuation -> 4.dp; else -> 6.dp })
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .4f), CircleShape))
                    }
                }
            }
        }
    }
}

/** Decode at the column width; source dimensions determine height, including portrait photos. */
@Composable
internal fun InlineImage(attachment: MediaContent.Attachment, onOpen: () -> Unit) {
    var ratio by remember(attachment.url) { mutableFloatStateOf(ImageRatios.get(attachment.url) ?: attachment.ratio) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        RemoteImage(attachment.url,
            Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable(onClickLabel = stringResource(R.string.ui_open_image_gallery), onClick = onOpen),
            attachment.alt ?: "Image", crop = false, widthPx = widthPx, fillWidth = true,
            onImageSize = { width, height ->
                ImageRatios.put(attachment.url, width, height)?.let { ratio = it }
            })
    }
}
