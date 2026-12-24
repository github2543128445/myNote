package app.mynote.ui.media

import android.graphics.Bitmap
import android.media.MediaRecorder
import android.os.Build
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import app.mynote.data.AttachmentEntity
import app.mynote.document.MediaKind
import app.mynote.media.EncryptedAttachmentDataSource
import app.mynote.media.PrivateMediaStore
import app.mynote.ui.components.MyNoteBottomSheet
import app.mynote.ui.components.MyNotePillButton
import app.mynote.ui.components.RoundIconButton
import app.mynote.ui.components.formatDuration
import app.mynote.ui.icons.MyNoteIcons
import app.mynote.ui.theme.MyNoteThemeTokens
import kotlinx.coroutines.delay
import java.io.File

/**
 * 全屏图片放大预览（支持双指缩放与拖动）。
 */
@Composable
fun FullPhotoViewerOverlay(
    attachment: AttachmentEntity,
    mediaStore: PrivateMediaStore,
    onDismiss: () -> Unit,
) {
    var bitmap by remember(attachment.id) { mutableStateOf<Bitmap?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(attachment.id) {
        bitmap = mediaStore.loadFullPhotoBitmap(attachment, maxEdgePx = 2400)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = newScale
                    if (newScale > 1f) {
                        offsetX += pan.x
                        offsetY += pan.y
                    } else {
                        offsetX = 0f
                        offsetY = 0f
                    }
                }
            },
    ) {
        bitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = attachment.originalName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY,
                    ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                icon = MyNoteIcons.Close,
                contentDescription = "关闭预览",
                onClick = onDismiss,
                elevated = false,
                tint = Color.White,
                modifier = Modifier.background(Color(0x66000000), CircleShape),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = attachment.originalName,
                color = Color.White,
                fontSize = 14.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * 加密视频/音频播放面板（基于 Media3 ExoPlayer + 自定义 SeekableByteChannel DataSource，无明文落盘）。
 */
@OptIn(UnstableApi::class)
@Composable
fun EncryptedMediaPlayerSheet(
    attachment: AttachmentEntity,
    mediaStore: PrivateMediaStore,
    isLocked: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MyNoteThemeTokens.colors
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(attachment.durationMs) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val player = remember(attachment.id) {
        val factory = DataSource.Factory { EncryptedAttachmentDataSource(mediaStore, attachment) }
        val mediaSource = ProgressiveMediaSource.Factory(factory)
            .createMediaSource(MediaItem.fromUri("mynote://attachment/${attachment.id}"))
        ExoPlayer.Builder(context).build().apply {
            setMediaSource(mediaSource)
            prepare()
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && duration > 0) {
                        durationMs = duration
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    errorMsg = "无法解码此媒体文件，原件已安全保留。"
                }
            })
        }
    }

    LaunchedEffect(isLocked) {
        if (isLocked) player.pause()
    }

    LaunchedEffect(player, isPlaying) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            if (player.duration > 0) durationMs = player.duration
            delay(250L)
        }
    }

    DisposableEffect(player) {
        onDispose {
            player.release()
        }
    }

    MyNoteBottomSheet(
        title = if (attachment.kind == MediaKind.VIDEO) "视频播放" else "音频播放",
        onDismiss = onDismiss,
    ) {
        if (errorMsg != null) {
            Text(text = errorMsg!!, color = colors.danger, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(12.dp))
        }
        if (attachment.kind == MediaKind.VIDEO) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        this.player = player
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            )
            Spacer(modifier = Modifier.height(12.dp))
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.field)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MyNoteIcons.Mic,
                    contentDescription = null,
                    tint = colors.gold,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = attachment.originalName,
                    color = colors.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        val maxDur = durationMs.coerceAtLeast(1L).toFloat()
        Slider(
            value = positionMs.coerceIn(0L, maxDur.toLong()).toFloat(),
            onValueChange = { pos ->
                positionMs = pos.toLong()
                player.seekTo(positionMs)
            },
            valueRange = 0f..maxDur,
            colors = SliderDefaults.colors(
                thumbColor = colors.yellow,
                activeTrackColor = colors.orange,
                inactiveTrackColor = colors.line,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = formatDuration(positionMs), color = colors.gray, fontSize = 12.sp)
            Text(text = formatDuration(durationMs), color = colors.gray, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.height(10.dp))
        MyNotePillButton(
            text = if (isPlaying) "暂停" else "播放",
            onClick = { if (isPlaying) player.pause() else player.play() },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 私有录音面板：直接录至应用内部 staging 目录，停止后加密入库并删除临时文件。
 */
@Composable
fun PrivateAudioRecorderSheet(
    mediaStore: PrivateMediaStore,
    onCaptured: (File, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MyNoteThemeTokens.colors
    var recording by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var tempFile by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }

    LaunchedEffect(recording) {
        if (recording) {
            val started = System.currentTimeMillis()
            while (recording) {
                elapsedMs = System.currentTimeMillis() - started
                delay(200L)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            tempFile?.delete()
        }
    }

    fun startRecording() {
        try {
            val outFile = mediaStore.createTempCaptureFile("m4a")
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(outFile.absolutePath)
            r.prepare()
            r.start()
            tempFile = outFile
            recorder = r
            elapsedMs = 0L
            errorMsg = null
            recording = true
        } catch (e: Exception) {
            errorMsg = "无法启动录音：${e.message ?: "请检查麦克风权限"}"
            tempFile?.delete()
            tempFile = null
        }
    }

    fun stopAndSave() {
        val out = tempFile ?: return
        val r = recorder
        recorder = null
        recording = false
        try {
            r?.stop()
            r?.release()
            tempFile = null
            onCaptured(out, "语音备忘录_${System.currentTimeMillis() / 1000}.m4a", "audio/mp4")
        } catch (e: Exception) {
            r?.release()
            out.delete()
            tempFile = null
            errorMsg = "录音保存失败：${e.message ?: "录音时长过短"}"
        }
    }

    MyNoteBottomSheet(
        title = "现场录音",
        onDismiss = {
            if (recording) {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                tempFile?.delete()
                tempFile = null
                recording = false
            }
            onDismiss()
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MyNoteIcons.Mic,
                    contentDescription = null,
                    tint = colors.gold,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = formatDuration(elapsedMs),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = colors.ink,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "录音仅加密保存在本应用内，不写入系统媒体库。",
                fontSize = 13.sp,
                color = colors.gray,
            )
            if (errorMsg != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = errorMsg!!, fontSize = 13.sp, color = colors.danger)
            }
            Spacer(modifier = Modifier.height(20.dp))
            MyNotePillButton(
                text = if (recording) "停止并插入" else "开始录音",
                onClick = { if (recording) stopAndSave() else startRecording() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 私有 CameraX 拍照/录像界面：直接写入应用私有 staging 目录，绝不写入系统相册。
 */
@Composable
fun PrivateCameraCaptureOverlay(
    isVideo: Boolean,
    mediaStore: PrivateMediaStore,
    onCaptured: (File, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { ContextCompat.getMainExecutor(context) }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var isRecordingVideo by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }

    LaunchedEffect(previewView, isVideo) {
        val pv = previewView ?: return@LaunchedEffect
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = pv.surfaceProvider
                }
                provider.unbindAll()
                if (isVideo) {
                    val recorder = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.HD))
                        .build()
                    val vc = VideoCapture.withOutput(recorder)
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, vc)
                    videoCapture = vc
                } else {
                    val ic = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, ic)
                    imageCapture = ic
                }
            }.onFailure {
                errorMsg = "无法启动相机：${it.message ?: "请检查相机权限"}"
            }
        }, executor)
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { activeRecording?.stop() }
            runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).also { previewView = it }
            },
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(
                icon = MyNoteIcons.Close,
                contentDescription = "取消拍摄",
                onClick = {
                    activeRecording?.stop()
                    onDismiss()
                },
                elevated = false,
                tint = Color.White,
                modifier = Modifier.background(Color(0x66000000), CircleShape),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = if (isVideo) "现场录像（仅存笔记内）" else "现场拍照（仅存笔记内）",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    color = Color(0xFFFF8484),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable {
                        if (isVideo) {
                            val vc = videoCapture ?: return@clickable
                            if (isRecordingVideo) {
                                activeRecording?.stop()
                                activeRecording = null
                                isRecordingVideo = false
                            } else {
                                val temp = mediaStore.createTempCaptureFile("mp4")
                                val opts = FileOutputOptions.Builder(temp).build()
                                isRecordingVideo = true
                                activeRecording = vc.output
                                    .prepareRecording(context, opts)
                                    .start(executor) { event ->
                                        if (event is VideoRecordEvent.Finalize) {
                                            isRecordingVideo = false
                                            if (event.hasError()) {
                                                temp.delete()
                                                errorMsg = "录像失败：${event.cause?.message ?: "请重试"}"
                                            } else {
                                                onCaptured(temp, "录像_${System.currentTimeMillis() / 1000}.mp4", "video/mp4")
                                            }
                                        }
                                    }
                            }
                        } else {
                            val ic = imageCapture ?: return@clickable
                            val temp = mediaStore.createTempCaptureFile("jpg")
                            val opts = ImageCapture.OutputFileOptions.Builder(temp).build()
                            ic.takePicture(
                                opts,
                                executor,
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        onCaptured(temp, "照片_${System.currentTimeMillis() / 1000}.jpg", "image/jpeg")
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        temp.delete()
                                        errorMsg = "拍照失败：${exception.message ?: "请重试"}"
                                    }
                                },
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isRecordingVideo) 28.dp else 60.dp)
                        .clip(if (isRecordingVideo) RoundedCornerShape(6.dp) else CircleShape)
                        .background(if (isVideo) Color(0xFFE03E3E) else Color(0xFFFFCF36)),
                )
            }
        }
    }
}
