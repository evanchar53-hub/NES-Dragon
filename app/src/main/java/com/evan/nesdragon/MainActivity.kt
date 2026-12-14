package com.evan.nesdragon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.evan.nesdragon.emu.ControllerMapper
import com.evan.nesdragon.emu.NesButtons
import com.evan.nesdragon.emu.NesCore
import com.evan.nesdragon.emu.SaveStateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

private object DragonPalette {
    val VoidBg = Color(0xFF090B10)
    val PanelBg = Color(0xFF131722)
    val PanelFocused = Color(0xFF221319)
    val Crimson = Color(0xFFD62828)
    val Gold = Color(0xFFFFD166)
    val Ember = Color(0xFFF77F00)
    val BorderDim = Color(0xFF2B3245)
    val TextMain = Color(0xFFF8F9FA)
    val TextMuted = Color(0xFF9AA5B1)
}

data class BundledRom(
    val title: String,
    val assetPath: String,
    val coverAssetPath: String? = null
)

private data class MapperRowItem(
    val label: String,
    val nesButton: Int
)

private fun createApuAudioTrack(): AudioTrack {
    val frameBytes = NesCore.SAMPLES_PER_FRAME * 2
    val minBufferBytes = AudioTrack.getMinBufferSize(
        NesCore.AUDIO_SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    ).coerceAtLeast(frameBytes * 2)
    val bufferSizeBytes = (minBufferBytes * 2).coerceAtLeast(frameBytes * 6)

    return AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(NesCore.AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setBufferSizeInBytes(bufferSizeBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build().apply {
            setVolume(1.0f)
            play()
        }
}

@Composable
private fun rememberDrawableBitmap(resName: String): ImageBitmap {
    val context = LocalContext.current
    return remember(resName) {
        val resId = context.resources.getIdentifier(resName, "drawable", context.packageName)
        val decoded = if (resId != 0) {
            BitmapFactory.decodeResource(context.resources, resId)
        } else {
            null
        }
        (decoded ?: Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(214, 40, 40))
        }).asImageBitmap()
    }
}

@Composable
private fun rememberAssetCoverBitmap(
    coverAssetPath: String?,
    fallback: ImageBitmap
): ImageBitmap {
    val context = LocalContext.current
    return remember(coverAssetPath) {
        if (coverAssetPath == null) {
            fallback
        } else {
            runCatching {
                context.assets.open(coverAssetPath).use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull() ?: fallback
        }
    }
}

class MainActivity : ComponentActivity() {
    private val nesCore = NesCore()
    private lateinit var controllerMapper: ControllerMapper
    private var pressedMask by mutableIntStateOf(0)
    private var showIntroVideo by mutableStateOf(true)
    private var activeRomTitle by mutableStateOf<String?>(null)
    private var showControllerMapper by mutableStateOf(false)
    private var listeningForButton by mutableStateOf<Int?>(null)
    private var remapVersion by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controllerMapper = ControllerMapper(this)
        setContent {
            MaterialTheme {
                val currentTitle = activeRomTitle
                if (showIntroVideo) {
                    IntroVideoScreen(
                        onFinished = { showIntroVideo = false }
                    )
                } else if (showControllerMapper) {
                    LunaMapperScreen(
                        controllerMapper = controllerMapper,
                        listeningForButton = listeningForButton,
                        remapVersion = remapVersion,
                        onSelectButtonToBind = { nesBtn -> listeningForButton = nesBtn },
                        onResetDefaults = {
                            controllerMapper.resetDefaults()
                            listeningForButton = null
                            remapVersion++
                        },
                        onClose = {
                            listeningForButton = null
                            showControllerMapper = false
                        }
                    )
                } else if (currentTitle == null) {
                    DragonRomSelectorScreen(
                        onLaunchRom = { rom ->
                            val bytes = assets.open(rom.assetPath).use { it.readBytes() }
                            if (nesCore.loadRom(bytes)) {
                                activeRomTitle = rom.title
                            }
                        },
                        onOpenLunaMapper = {
                            showControllerMapper = true
                        }
                    )
                } else {
                    DragonEmulatorScreen(
                        romTitle = currentTitle,
                        nesCore = nesCore,
                        buttonMask = pressedMask,
                        onExitToMenu = {
                            pressedMask = 0
                            nesCore.setButtons(0)
                            activeRomTitle = null
                        }
                    )
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (showIntroVideo) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                showIntroVideo = false
            }
            return true
        }

        val pendingBtn = listeningForButton
        if (showControllerMapper && pendingBtn != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.keyCode != KeyEvent.KEYCODE_BACK) {
                    controllerMapper.bindKeyCode(pendingBtn, event.keyCode)
                }
                listeningForButton = null
                remapVersion++
            }
            return true
        }

        if (showControllerMapper) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                showControllerMapper = false
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (activeRomTitle == null) {
            return super.dispatchKeyEvent(event)
        }

        val mapped = controllerMapper.mapKeyEventToNesButton(event.keyCode)
        if (mapped != 0) {
            pressedMask = if (event.action == KeyEvent.ACTION_DOWN) {
                pressedMask or mapped
            } else {
                pressedMask and mapped.inv()
            }
            nesCore.setButtons(pressedMask)
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            pressedMask = 0
            nesCore.setButtons(0)
            activeRomTitle = null
            return true
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!showIntroVideo &&
            activeRomTitle != null &&
            event.isFromSource(InputDevice.SOURCE_JOYSTICK) &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val stickX = event.getAxisValue(MotionEvent.AXIS_X)
            val stickY = event.getAxisValue(MotionEvent.AXIS_Y)

            var mask = pressedMask and
                (NesButtons.LEFT or NesButtons.RIGHT or NesButtons.UP or NesButtons.DOWN).inv()
            if (hatX < -0.5f || stickX < -0.5f) mask = mask or NesButtons.LEFT
            if (hatX > 0.5f || stickX > 0.5f) mask = mask or NesButtons.RIGHT
            if (hatY < -0.5f || stickY < -0.5f) mask = mask or NesButtons.UP
            if (hatY > 0.5f || stickY > 0.5f) mask = mask or NesButtons.DOWN

            pressedMask = mask
            nesCore.setButtons(pressedMask)
            return true
        }
        return super.onGenericMotionEvent(event)
    }
}

@Composable
private fun IntroVideoScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val rawResId = remember {
        context.resources.getIdentifier("nes_dragon_intro", "raw", context.packageName)
    }

    LaunchedEffect(rawResId) {
        if (rawResId == 0) {
            onFinished()
        }
    }

    if (rawResId == 0) return

    val videoUri = remember(rawResId) {
        Uri.parse("android.resource://${context.packageName}/$rawResId")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { onFinished() },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoURI(videoUri)
                    setOnPreparedListener { mp ->
                        mp.isLooping = false
                        start()
                    }
                    setOnCompletionListener {
                        onFinished()
                    }
                    setOnErrorListener { _, _, _ ->
                        onFinished()
                        true
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        Text(
            text = "PRESS ANY BUTTON TO SKIP",
            color = DragonPalette.Gold.copy(alpha = 0.75f),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(24.dp)
        )
    }
}

private fun loadAssetsRoms(context: Context): List<BundledRom> {
    val romEntries = context.assets.list("roms") ?: emptyArray()
    val coverEntries = context.assets.list("covers") ?: emptyArray()
    val coverByBaseName = coverEntries
        .filter {
            it.endsWith(".png", ignoreCase = true) ||
                it.endsWith(".jpg", ignoreCase = true) ||
                it.endsWith(".jpeg", ignoreCase = true) ||
                it.endsWith(".webp", ignoreCase = true)
        }
        .associateBy { it.substringBeforeLast('.').lowercase() }

    return romEntries
        .filter { it.endsWith(".nes", ignoreCase = true) }
        .sorted()
        .map { fileName ->
            val baseName = fileName.substringBeforeLast('.')
            val matchedCover = coverByBaseName[baseName.lowercase()]
            BundledRom(
                title = baseName.replace('_', ' '),
                assetPath = "roms/$fileName",
                coverAssetPath = matchedCover?.let { "covers/$it" }
            )
        }
}

@Composable
private fun DragonBannerHeader(
    bannerBitmap: ImageBitmap,
    iconBitmap: ImageBitmap,
    focusedRom: BundledRom?,
    totalRoms: Int,
    onOpenLunaMapper: () -> Unit
) {
    val pixelShape = RoundedCornerShape(2.dp)
    val previewArt = rememberAssetCoverBitmap(
        coverAssetPath = focusedRom?.coverAssetPath,
        fallback = iconBitmap
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(124.dp)
            .background(DragonPalette.PanelBg, pixelShape)
            .border(2.dp, DragonPalette.Crimson, pixelShape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Image(
            bitmap = bannerBitmap,
            contentDescription = "NES Dragon Banner",
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(16f / 9f)
                .border(1.dp, DragonPalette.Gold, pixelShape)
        )

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(DragonPalette.VoidBg, pixelShape)
                .border(1.dp, DragonPalette.BorderDim, pixelShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                bitmap = previewArt,
                contentDescription = "Selected Cartridge Cover",
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Low,
                modifier = Modifier
                    .size(72.dp)
                    .border(
                        width = 2.dp,
                        color = if (focusedRom != null) DragonPalette.Gold else DragonPalette.BorderDim,
                        shape = pixelShape
                    )
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (focusedRom != null) {
                        "SELECTED: ${focusedRom.title.uppercase()}"
                    } else {
                        "CARTRIDGE BAY ($totalRoms ROMS)"
                    },
                    color = DragonPalette.Gold,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = focusedRom?.assetPath ?: "assets/roms/*.nes",
                    color = DragonPalette.Ember,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "DPAD: SCROLL  |  A: START",
                    color = DragonPalette.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        Button(
            onClick = onOpenLunaMapper,
            shape = pixelShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = DragonPalette.Crimson,
                contentColor = DragonPalette.Gold
            )
        ) {
            Text(
                text = "LUNA PAD MAP",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DragonRomSelectorScreen(
    onLaunchRom: (BundledRom) -> Unit,
    onOpenLunaMapper: () -> Unit
) {
    val context = LocalContext.current
    val roms = remember { loadAssetsRoms(context) }
    var focusedRom by remember { mutableStateOf(roms.firstOrNull()) }
    val cardShape = RoundedCornerShape(2.dp)

    val dragonIconBitmap = rememberDrawableBitmap("nes_dragon_icon")
    val dragonBannerBitmap = rememberDrawableBitmap("nes_dragon_banner_art")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DragonPalette.VoidBg)
            .padding(24.dp)
    ) {
        DragonBannerHeader(
            bannerBitmap = dragonBannerBitmap,
            iconBitmap = dragonIconBitmap,
            focusedRom = focusedRom,
            totalRoms = roms.size,
            onOpenLunaMapper = onOpenLunaMapper
        )
        Spacer(modifier = Modifier.height(18.dp))

        if (roms.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "NO CARTRIDGES FOUND IN app/src/main/assets/roms/",
                    color = DragonPalette.Ember,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(roms) { rom ->
                    var isFocused by remember { mutableStateOf(false) }
                    val hasSave = remember(rom.title) {
                        SaveStateManager.hasSaveState(context, rom.title, 1)
                    }
                    val cardArt = rememberAssetCoverBitmap(
                        coverAssetPath = rom.coverAssetPath,
                        fallback = dragonIconBitmap
                    )

                    Card(
                        shape = cardShape,
                        colors = CardDefaults.cardColors(
                            containerColor = if (isFocused) DragonPalette.PanelFocused else DragonPalette.PanelBg
                        ),
                        border = BorderStroke(
                            width = if (isFocused) 3.dp else 1.dp,
                            color = if (isFocused) DragonPalette.Gold else DragonPalette.BorderDim
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged {
                                isFocused = it.isFocused
                                if (it.isFocused) {
                                    focusedRom = rom
                                }
                            }
                            .focusable()
                            .clickable { onLaunchRom(rom) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .background(DragonPalette.VoidBg, cardShape)
                                    .border(
                                        width = if (isFocused) 2.dp else 1.dp,
                                        color = if (isFocused) DragonPalette.Crimson else DragonPalette.BorderDim,
                                        shape = cardShape
                                    )
                            ) {
                                Image(
                                    bitmap = cardArt,
                                    contentDescription = "${rom.title} Cover",
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.Low,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isFocused) "> ${rom.title.uppercase()}" else rom.title.uppercase(),
                                    color = if (isFocused) DragonPalette.Gold else DragonPalette.TextMain,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (hasSave) "SAVED SLOT 1 READY" else "[${rom.assetPath}]",
                                    color = if (hasSave) DragonPalette.Gold else if (isFocused) DragonPalette.Ember else DragonPalette.TextMuted,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LunaMapperScreen(
    controllerMapper: ControllerMapper,
    listeningForButton: Int?,
    remapVersion: Int,
    onSelectButtonToBind: (Int) -> Unit,
    onResetDefaults: () -> Unit,
    onClose: () -> Unit
) {
    val shape = RoundedCornerShape(2.dp)
    val buttonRows = remember {
        listOf(
            MapperRowItem("NES A BUTTON", NesButtons.A),
            MapperRowItem("NES B BUTTON", NesButtons.B),
            MapperRowItem("NES START", NesButtons.START),
            MapperRowItem("NES SELECT", NesButtons.SELECT),
            MapperRowItem("D-PAD UP", NesButtons.UP),
            MapperRowItem("D-PAD DOWN", NesButtons.DOWN),
            MapperRowItem("D-PAD LEFT", NesButtons.LEFT),
            MapperRowItem("D-PAD RIGHT", NesButtons.RIGHT)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DragonPalette.VoidBg)
            .padding(28.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LUNA CONTROLLER MAPPING (BLUETOOTH)",
                color = DragonPalette.Gold,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                style = MaterialTheme.typography.headlineSmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onResetDefaults,
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = DragonPalette.PanelBg)
                ) {
                    Text(
                        text = "RESET",
                        color = DragonPalette.TextMain,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Button(
                    onClick = onClose,
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = DragonPalette.Crimson)
                ) {
                    Text(
                        text = "DONE",
                        color = DragonPalette.Gold,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = if (listeningForButton != null) {
                ">>> PRESS ANY BUTTON ON YOUR LUNA CONTROLLER NOW <<<"
            } else {
                "SELECT AN NES BUTTON BELOW, THEN PRESS ANY LUNA BUTTON TO BIND"
            },
            color = if (listeningForButton != null) DragonPalette.Gold else DragonPalette.Ember,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(18.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(buttonRows) { rowItem ->
                val nesBtn = rowItem.nesButton
                val boundCode = remember(remapVersion, nesBtn) {
                    controllerMapper.getBoundKeyCode(nesBtn)
                }
                val isListening = listeningForButton == nesBtn
                var isFocused by remember { mutableStateOf(false) }

                Card(
                    shape = shape,
                    colors = CardDefaults.cardColors(
                        containerColor = if (isListening) DragonPalette.Crimson else DragonPalette.PanelBg
                    ),
                    border = BorderStroke(
                        width = if (isFocused || isListening) 3.dp else 1.dp,
                        color = if (isFocused || isListening) DragonPalette.Gold else DragonPalette.BorderDim
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused }
                        .focusable()
                        .clickable { onSelectButtonToBind(nesBtn) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = rowItem.label,
                            color = DragonPalette.TextMain,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                        val keyLabelText = if (isListening) {
                            "[PRESS LUNA KEY]"
                        } else {
                            "[${ControllerMapper.keyCodeLabel(boundCode)}]"
                        }
                        Text(
                            text = keyLabelText,
                            color = DragonPalette.Gold,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DragonEmulatorScreen(
    romTitle: String,
    nesCore: NesCore,
    buttonMask: Int,
    onExitToMenu: () -> Unit
) {
    val context = LocalContext.current
    val bitmap = remember {
        Bitmap.createBitmap(NesCore.SCREEN_WIDTH, NesCore.SCREEN_HEIGHT, Bitmap.Config.ARGB_8888)
    }
    val dragonIconBitmap = rememberDrawableBitmap("nes_dragon_icon")
    val audioTrack = remember { createApuAudioTrack() }
    var frameCounter by remember { mutableIntStateOf(0) }
    var statusBanner by remember { mutableStateOf("") }

    DisposableEffect(audioTrack) {
        onDispose {
            runCatching {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.release()
            }
        }
    }

    LaunchedEffect(romTitle, audioTrack) {
        val targetFrameMs = 16L
        withContext(Dispatchers.Default) {
            while (isActive) {
                val frameStart = System.nanoTime()
                nesCore.stepFrame()
                audioTrack.write(
                    nesCore.audioBuffer,
                    0,
                    NesCore.SAMPLES_PER_FRAME,
                    AudioTrack.WRITE_BLOCKING
                )
                withContext(Dispatchers.Main) {
                    bitmap.setPixels(
                        nesCore.frameBuffer,
                        0,
                        NesCore.SCREEN_WIDTH,
                        0,
                        0,
                        NesCore.SCREEN_WIDTH,
                        NesCore.SCREEN_HEIGHT
                    )
                    frameCounter++
                }
                val elapsedMs = (System.nanoTime() - frameStart) / 1_000_000L
                val sleepMs = targetFrameMs - elapsedMs
                if (sleepMs > 1L) {
                    delay(sleepMs)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DragonPalette.VoidBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DragonPalette.PanelBg)
                .border(1.dp, DragonPalette.BorderDim)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Image(
                    bitmap = dragonIconBitmap,
                    contentDescription = "NES Dragon Emblem",
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.size(32.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "NES DRAGON // ${romTitle.uppercase()} [0x${buttonMask.toString(16).uppercase()}] $statusBanner",
                    color = DragonPalette.Gold,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val saved = SaveStateManager.saveState(context, romTitle, 1, nesCore.exportStateBytes())
                        statusBanner = if (saved) "• SAVED SLOT 1" else "• SAVE FAILED"
                    },
                    shape = RoundedCornerShape(2.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DragonPalette.PanelFocused)
                ) {
                    Text(
                        text = "SAVE",
                        color = DragonPalette.Gold,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = {
                        val bytes = SaveStateManager.loadState(context, romTitle, 1)
                        statusBanner = if (bytes != null && nesCore.importStateBytes(bytes)) {
                            "• LOADED SLOT 1"
                        } else {
                            "• NO SAVE"
                        }
                    },
                    shape = RoundedCornerShape(2.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DragonPalette.PanelFocused)
                ) {
                    Text(
                        text = "LOAD",
                        color = DragonPalette.Gold,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = onExitToMenu,
                    shape = RoundedCornerShape(2.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DragonPalette.Crimson,
                        contentColor = DragonPalette.Gold
                    )
                ) {
                    Text(
                        text = "EJECT",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(NesCore.SCREEN_WIDTH.toFloat() / NesCore.SCREEN_HEIGHT.toFloat())
                    .background(Color.Black)
            ) {
                val imageBitmap = remember(frameCounter) { bitmap.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = romTitle,
                    contentScale = ContentScale.FillBounds,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize()
                )

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = 6f
                    var y = 0f
                    while (y < size.height) {
                        drawLine(
                            color = Color.Black.copy(alpha = 0.16f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 2f
                        )
                        y += step
                    }
                }
            }
        }
    }
}
