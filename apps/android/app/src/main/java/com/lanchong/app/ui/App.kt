package com.lanchong.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import com.lanchong.app.data.ImageStore
import com.lanchong.app.data.ModelStore
import com.lanchong.app.data.ResultCache
import com.lanchong.app.data.ResultCachePolicy
import com.lanchong.app.data.SettingsStore
import com.lanchong.app.engine.Modes
import com.lanchong.app.engine.RetouchCancelled
import com.lanchong.app.engine.RetouchPipeline
import com.lanchong.app.engine.ErrorPolicy
import com.lanchong.app.engine.PromptBudget
import com.lanchong.app.engine.RetouchException
import com.lanchong.app.service.GlobalJobGate
import com.lanchong.app.service.ProcessingService
import com.lanchong.app.service.TaskStateHolder
import com.lanchong.app.service.TaskStateMachine
import com.lanchong.app.translate.AnalysisTranslator
import com.lanchong.app.translate.TranslateCancelled
import com.lanchong.app.translate.TranslateException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

// 颜色令牌见 Theme.kt（浅色/深色/跟随系统）

private enum class Screen { Home, Analyzing, Result, Detail, Saved, Models, Settings, Failed }

// 外层图层：Main 内各页与沉浸/详情之间统一 Push/Pop 滑动+视差+淡入
private enum class Layer { Main, Immersive, Detail }

/** 调色完成快照：用户不在任务页时暂存，不覆盖正在浏览的缓存结果。 */
private data class CompletedResult(
    val bitmap: Bitmap,
    val sourceBitmap: Bitmap?,
    val originalBitmap: Bitmap?,
    val headLatent: FloatArray?,
    val previewLutSize: Int,
    val exportAsPng: Boolean,
    val exportCapped: Boolean,
    val cropApplied: Boolean,
    val cropAreaRatio: Float?,
    val cropNote: String?,
    val analysisEn: String,
    val analysisZh: String,
    val translateFailed: Boolean,
    val translateError: String,
    val timingsText: String
)

@Composable
fun LanChongApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var screen by remember { mutableStateOf(Screen.Home) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var previewFailed by remember { mutableStateOf(false) }
    // RAW 来源标注（显影成功/回退内嵌预览），非 RAW 为 null 不显示
    var previewNote by remember { mutableStateOf<String?>(null) }
    var resultBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var sourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    // 真原图（未裁剪未调色，详情「按住看原图」用）
    var originalBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var modelsReturn by remember { mutableStateOf(Screen.Home) }
    // 沉浸看图覆盖层：null=关闭，0=原图预览（选图后/调色中），1=调色结果。
    // 与 screen 解耦：调色中打开不中断任务，完成后底层切 Result、图自动换结果。
    var immersiveKind by remember { mutableStateOf<Int?>(null) }
    // 主滚动状态上提：进出沉浸/详情图层时不重置滚动位置
    val mainScrollState = rememberScrollState()
    // 设置（持久化，真实生效）
    var promptText by remember { mutableStateOf(SettingsStore.prompt(context)) }
    var translateEnabled by remember { mutableStateOf(SettingsStore.translate(context)) }
    var smartCrop by remember { mutableStateOf(SettingsStore.smartCrop(context)) }
    var compareOnFinish by remember { mutableStateOf(SettingsStore.compareOnFinish(context)) }
    var appTheme by remember { mutableStateOf(AppTheme.fromKey(SettingsStore.theme(context))) }
    // 本次结果的智能构图状态（结果页标注/警告/详情左图标签用）
    var cropApplied by remember { mutableStateOf(false) }
    var cropAreaRatio by remember { mutableStateOf<Float?>(null) }
    var cropNote by remember { mutableStateOf<String?>(null) }
    var jpegQuality by remember { mutableIntStateOf(SettingsStore.jpegQuality(context)) }
    var lutPreviewSize by remember { mutableIntStateOf(SettingsStore.lutPreviewSize(context)) }
    var lutExportSize by remember { mutableIntStateOf(SettingsStore.lutExportSize(context)) }
    // 本次结果的调色 latent 与预览档：保存/分享按导出档重烘 LUT 用
    var resultHeadLatent by remember { mutableStateOf<FloatArray?>(null) }
    var resultPreviewLutSize by remember {
        mutableIntStateOf(SettingsStore.DEFAULT_LUT_PREVIEW)
    }
    // 源图含透明像素时保存/分享按 PNG 导出（保留透明通道）
    var resultExportAsPng by remember { mutableStateOf(false) }
    // 源图长边超 16384 已等比缩小（结果页小字告知，不静默缩小）
    var resultExportCapped by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 全局 job 互斥（规格「模型调度」+审计 P1-2）：调色/翻译/导出与
    // 权重下载/导入/删除共用进程级 GlobalJobGate，任一在跑时拒绝
    // 新任务，防双模型并发驻留与推理途中权重被替换成混版。门不随
    // Activity 重建丢失（旧 remember 状态重建后会误判无任务）。
    var jobName by remember { mutableStateOf("") }
    // 任务状态机（规格「后台保活」）：取消/完成判定走合法迁移。
    // 状态存 holder（remember 的同一实例），协程闭包捕获 holder 而非
    // 某一刻的 State 值，finally 迁移读最新状态不被陈旧闭包误拒。
    val taskStateHolder = remember { TaskStateHolder() }
    fun applyTaskEvent(event: TaskStateMachine.Event): Boolean =
        taskStateHolder.apply(event)
    fun tryBeginJob(name: String): Boolean {
        if (!GlobalJobGate.gate.tryAcquire(name)) {
            val holder = GlobalJobGate.gate.currentHolder() ?: jobName
            toast = "已有任务进行中（$holder），请等它完成再试"
            return false
        }
        jobName = name
        return true
    }
    fun endJob(name: String) {
        if (name.isNotEmpty()) GlobalJobGate.gate.release(name)
        if (jobName == name) jobName = ""
    }
    var analysisEn by remember { mutableStateOf("") }
    var analysisZh by remember { mutableStateOf("") }
    var translateFailed by remember { mutableStateOf(false) }
    var translateError by remember { mutableStateOf("") }
    var translating by remember { mutableStateOf(false) }
    var timingsText by remember { mutableStateOf("") }
    var stageText by remember { mutableStateOf("") }
    var streamText by remember { mutableStateOf("") }
    var elapsedSec by remember { mutableIntStateOf(0) }
    // 计时起始时间戳（elapsedRealtime）：显示值=时间戳差，进程被冻结恢复后仍是真实耗时
    var analyzeStartElapsed by remember { mutableLongStateOf(0L) }
    var errorMsg by remember { mutableStateOf("") }
    // 失败页出口动作（ErrorPolicy.ExitAction 接入渲染，审计 P1-5）
    var errorAction by remember {
        mutableStateOf(ErrorPolicy.ExitAction.Retry)
    }
    var cancelling by remember { mutableStateOf(false) }
    val cancelFlag = remember { AtomicBoolean(false) }
    // 调色任务与当前浏览界面解耦：进行中可回主页
    // 浏览缓存，但不可发起新任务；完成时不在任务页则暂存待查看。
    var retouchRunning by remember { mutableStateOf(false) }
    var taskPreview by remember { mutableStateOf<Bitmap?>(null) }
    var pendingResult by remember { mutableStateOf<CompletedResult?>(null) }
    var savedUri by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var importMode by remember { mutableIntStateOf(0) } // 0=权重zip 1=单个文件 2=翻译模型 3=构图模型
    // 调色模式与各模式配置（界面中文，prompt 英文）
    var mode by remember { mutableStateOf(Modes.Mode.Auto) }
    var styleTagZh by remember { mutableStateOf<String?>("梦幻粉") }
    var styleCustom by remember { mutableStateOf("") }
    var paramValues by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var mixerExpanded by remember { mutableStateOf(false) }
    var modelsVersion by remember { mutableIntStateOf(0) }
    var modelFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var missing by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    // 调色包就绪走唯一入口查清单（审计 P1-6），missing 只作展示明细
    var retouchReady by remember { mutableStateOf(false) }
    var retouchIncompatible by remember { mutableStateOf(false) }
    // 首页「去导入模型」直达设置→模型管理；普通进设置回一级目录
    var settingsOpenModels by remember { mutableStateOf(false) }

    LaunchedEffect(screen, modelsVersion) {
        withContext(Dispatchers.IO) {
            modelFiles = ModelStore.listModels(context)
            missing = ModelStore.missingFiles(context)
            retouchReady = ModelStore.packReady(context, "retouch")
            retouchIncompatible = ModelStore.manifestIncompatible(context, "retouch")
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) { delay(3000); toast = null }
    }
    LaunchedEffect(retouchRunning) {
        if (retouchRunning) {
            // delay 只作刷新节拍；显示值始终是时间戳差，
            // 后台冻结恢复后第一拍即显示真实耗时（旧版 delay 计数冻结时也停）。
            while (retouchRunning) {
                elapsedSec = ((SystemClock.elapsedRealtime() - analyzeStartElapsed) / 1000)
                    .toInt().coerceAtLeast(0)
                delay(500)
            }
        }
    }

    var pendingStart by remember { mutableStateOf<Pair<Uri, Boolean>?>(null) }
    var notifPermAnswered by remember { mutableIntStateOf(0) }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        com.lanchong.app.service.DiagLog.log(context, "通知权限请求结果 granted=$granted")
        notifPermAnswered++
    }
    fun applyCompletedResult(done: CompletedResult) {
        resultBitmap = done.bitmap
        sourceBitmap = done.sourceBitmap
        originalBitmap = done.originalBitmap
        resultHeadLatent = done.headLatent
        resultPreviewLutSize = done.previewLutSize
        resultExportAsPng = done.exportAsPng
        resultExportCapped = done.exportCapped
        cropApplied = done.cropApplied
        cropAreaRatio = done.cropAreaRatio
        cropNote = done.cropNote
        analysisEn = done.analysisEn
        analysisZh = done.analysisZh
        translateFailed = done.translateFailed
        translateError = done.translateError
        timingsText = done.timingsText
    }

    fun startRetouch(uri: Uri, forceNoCrop: Boolean = false) {
        if (!ViewFlowPolicy.canStartRetouch(retouchRunning)) {
            toast = "调色任务进行中，可回主页浏览缓存，取消当前任务后才能发起新任务"
            return
        }
        // v2.2: 无通知权限时 HyperOS 隐藏 FGS 通知并冻结进程, 开始前先申请
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            pendingStart = uri to forceNoCrop
            notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        pendingStart = uri to forceNoCrop
        notifPermAnswered++
    }
    fun startRetouchRun(uri: Uri, forceNoCrop: Boolean = false, cacheKey: String? = null) {
        // 指令先拼好并做预算检查（审计 P1-7）：超长在占互斥门/启
        // 前台服务/视觉推理之前就拦下，中文提示不白等。
        val prompt = when (mode) {
            Modes.Mode.Style -> {
                val instruction = if (styleCustom.isNotBlank()) {
                    Modes.convertStyleInput(styleCustom)
                } else {
                    val en = Modes.STYLE_TAGS
                        .firstOrNull { it.first == styleTagZh }?.second
                        ?: "Dreamy Pink"
                    Modes.styleInstructionForTag(en)
                }
                Modes.stylePrompt(instruction)
            }
            Modes.Mode.Param -> Modes.paramPrompt(paramValues)
            else -> SettingsStore.prompt(context)
        }
        if (!PromptBudget.withinBudget(prompt)) {
            toast = "指令太长（估算超过模型上下文预算），请缩短自定义指令后重试"
            return
        }
        if (!ViewFlowPolicy.canStartRetouch(retouchRunning)) {
            toast = "调色任务进行中，可回主页浏览缓存，取消当前任务后才能发起新任务"
            return
        }
        if (!tryBeginJob("调色")) return
        retouchRunning = true
        taskPreview = preview
        pendingResult = null
        applyTaskEvent(TaskStateMachine.Event.Start)
        val cropEnabled = smartCrop && !forceNoCrop
        cancelFlag.set(false)
        cancelling = false
        streamText = ""
        stageText = "正在准备…"
        resultBitmap = null
        sourceBitmap = null
        originalBitmap = null
        resultHeadLatent = null
        resultExportAsPng = false
        resultExportCapped = false
        cropApplied = false
        cropAreaRatio = null
        cropNote = null
        analysisEn = ""
        analysisZh = ""
        translateFailed = false
        elapsedSec = 0
        analyzeStartElapsed = SystemClock.elapsedRealtime()
        screen = Screen.Analyzing
        // 前台点击开始时启动前台服务（Android 14+ 合规）：调色+翻译全程
        // 切后台继续跑，通知显示阶段；完成/失败/取消在 finally 停止。
        val fgsToken = ProcessingService.start(context, stageText)
        if (fgsToken == null) {
            toast = "后台保活启动失败，切后台可能被暂停，请尽量留在前台等待"
        }
        val appContext = context.applicationContext
        scope.launch(Dispatchers.Default) {
            var finishedOk = false
            try {
                val result = RetouchPipeline.run(
                    context = context,
                    uri = uri,
                    prompt = prompt,
                    isCancelled = { cancelFlag.get() },
                    onStage = { stage ->
                        scope.launch(Dispatchers.Main) { stageText = stage }
                        ProcessingService.update(context, stage)
                    },
                    onPiece = { piece ->
                        scope.launch(Dispatchers.Main) { streamText += piece }
                    },
                    mask = if (mode == Modes.Mode.Param) {
                        Modes.paramMask(paramValues)
                    } else null,
                    cropEnabled = cropEnabled,
                    previewLutSize = SettingsStore.lutPreviewSize(context)
                )
                // 翻译第二遍（设置开启时）：阶段提示「正在翻译成中文…」，
                // 失败不挡结果图，结果页显示翻译失败+重试，绝不展示乱译。
                var zh = ""
                var zhFailed = false
                var zhError = ""
                var translateSec = 0.0
                if (com.lanchong.app.data.TranslatePolicy.shouldTranslate(
                        SettingsStore.translate(context), result.analysisEn)) {
                    val t0 = System.nanoTime()
                    try {
                        zh = AnalysisTranslator.translate(
                            context, result.analysisEn,
                            isCancelled = { cancelFlag.get() },
                            onStage = { stage ->
                                scope.launch(Dispatchers.Main) { stageText = stage }
                                ProcessingService.update(context, stage)
                            }
                        )
                    } catch (e: TranslateCancelled) {
                        throw RetouchCancelled()
                    } catch (t: Throwable) {
                        zhFailed = true
                        zhError = t.message ?: ""
                    }
                    translateSec = (System.nanoTime() - t0) / 1e9
                }
                withContext(Dispatchers.Main) {
                    val timings = result.stageSeconds.toMutableMap()
                    if (translateSec > 0) timings["翻译"] = translateSec
                    val completed = CompletedResult(
                        bitmap = result.bitmap,
                        sourceBitmap = result.sourceBitmap,
                        originalBitmap = result.originalBitmap,
                        headLatent = result.headLatent,
                        previewLutSize = result.previewLutSize,
                        exportAsPng = result.exportAsPng,
                        exportCapped = result.exportCapped,
                        cropApplied = result.cropBox != null && result.cropNote == null,
                        cropAreaRatio = result.cropAreaRatio,
                        cropNote = result.cropNote,
                        analysisEn = result.analysisEn,
                        analysisZh = zh,
                        translateFailed = zhFailed,
                        translateError = zhError,
                        timingsText = timings.entries.joinToString(" · ") { (k, v) ->
                            "$k ${"%.1f".format(v)}s"
                        }
                    )
                    when (ViewFlowPolicy.taskEndDestination(screen == Screen.Analyzing)) {
                        ViewFlowPolicy.TaskEndDestination.ApplyNow -> {
                            applyCompletedResult(completed)
                            // 调色完成默认落分析结果页；设置开「默认显示对比线」才直进对比页
                            immersiveKind = null
                            screen = if (ViewFlowPolicy.finishOpensCompare(compareOnFinish)) {
                                Screen.Detail
                            } else {
                                Screen.Result
                            }
                        }
                        ViewFlowPolicy.TaskEndDestination.HoldPending -> {
                            // 正在主页/浏览缓存：不抢屏、不覆盖当前结果，
                            // 暂存并提示，首页横幅点开查看。
                            pendingResult = completed
                            toast = "调色完成，点首页提示查看结果"
                        }
                    }
                    finishedOk = true
                    // 成功写缓存（规格第 15 节）；写失败静默降级不挡结果
                    if (cacheKey != null && !zhFailed) {
                        scope.launch(Dispatchers.IO) {
                            ResultCache.store(
                                context, cacheKey,
                                ResultCache.Cached(
                                    bitmap = result.bitmap,
                                    sourceBitmap = result.sourceBitmap,
                                    originalBitmap = result.originalBitmap,
                                    analysisEn = result.analysisEn,
                                    analysisZh = zh,
                                    cropApplied = result.cropBox != null &&
                                        result.cropNote == null,
                                    cropAreaRatio = result.cropAreaRatio,
                                    cropNote = result.cropNote,
                                    headLatent = result.headLatent,
                                    previewLutSize = result.previewLutSize,
                                    exportAsPng = result.exportAsPng,
                                    exportCapped = result.exportCapped
                                )
                            )
                        }
                    }
                }
            } catch (e: RetouchCancelled) {
                withContext(Dispatchers.Main) {
                    applyTaskEvent(TaskStateMachine.Event.CancelConfirmed)
                    cancelling = false
                    if (screen == Screen.Analyzing) screen = Screen.Home
                    toast = "已取消调色任务，现在可以发起新任务"
                }
            } catch (e: OutOfMemoryError) {
                // OOM 不闪退：中文文案+出口（规格「错误状态」）
                withContext(Dispatchers.Main) {
                    applyTaskEvent(TaskStateMachine.Event.Fail)
                    cancelling = false
                    val p = ErrorPolicy.present(
                        ErrorPolicy.Stage.Render, e.javaClass.name, e.message
                    )
                    errorMsg = ErrorPolicy.displayText(p)
                    errorAction = p.action
                    // 失败回已选图（首页保留选图）带提示，可改配置重试
                    if (screen == Screen.Analyzing) {
                        immersiveKind = null
                        screen = Screen.Home
                    }
                    toast = errorMsg
                }
            } catch (e: Exception) {
                // 普通异常一律走 ErrorPolicy（审计 P1-5）：流水线已带
                // Presentation 的直接用，其余分类后中文文案+出口，
                // 不把英文/native 原文当主文案甩给用户。
                withContext(Dispatchers.Main) {
                    applyTaskEvent(TaskStateMachine.Event.Fail)
                    cancelling = false
                    val p = (e as? RetouchException)?.presentation
                        ?: ErrorPolicy.present(
                            ErrorPolicy.Stage.Analysis, e.javaClass.name, e.message
                        )
                    errorMsg = ErrorPolicy.displayText(p)
                    errorAction = p.action
                    // 失败回已选图（首页保留选图）带提示，可改配置重试
                    if (screen == Screen.Analyzing) {
                        immersiveKind = null
                        screen = Screen.Home
                    }
                    toast = errorMsg
                }
            } catch (e: Throwable) {
                // UnsatisfiedLinkError 等 Error 也不闪退
                withContext(Dispatchers.Main) {
                    applyTaskEvent(TaskStateMachine.Event.Fail)
                    cancelling = false
                    val p = ErrorPolicy.present(
                        ErrorPolicy.Stage.Analysis, e.javaClass.name, e.message
                    )
                    errorMsg = ErrorPolicy.displayText(p)
                    errorAction = p.action
                    // 失败回已选图（首页保留选图）带提示，可改配置重试
                    if (screen == Screen.Analyzing) {
                        immersiveKind = null
                        screen = Screen.Home
                    }
                    toast = errorMsg
                }
            } finally {
                // Activity 重建会取消 rememberCoroutineScope：finally 里
                // 普通 withContext(Main) 会抛 CancellationException，
                // 后面的停服务/放 token 永不执行，FGS+WakeLock 泄漏
                // （审计 P1-1）。NonCancellable 保证收尾必达，token
                // 必释放、互斥门必放。
                try {
                    withContext(NonCancellable + Dispatchers.Main) {
                        if (finishedOk) applyTaskEvent(TaskStateMachine.Event.Complete)
                    }
                } finally {
                    ProcessingService.stop(
                        appContext,
                        if (finishedOk) "调色完成，点开查看结果" else null,
                        fgsToken
                    )
                    withContext(NonCancellable + Dispatchers.Main) {
                        retouchRunning = false
                        cancelling = false
                    }
                    endJob("调色")
                }
            }
        }
    }

    fun applyCached(hit: ResultCache.Cached) {
        resultBitmap = hit.bitmap
        sourceBitmap = hit.sourceBitmap
        originalBitmap = hit.originalBitmap ?: hit.sourceBitmap
        resultHeadLatent = hit.headLatent
        resultPreviewLutSize = hit.previewLutSize
        resultExportAsPng = hit.exportAsPng
        resultExportCapped = hit.exportCapped
        cropApplied = hit.cropApplied
        cropAreaRatio = hit.cropAreaRatio
        cropNote = hit.cropNote
        analysisEn = hit.analysisEn
        analysisZh = hit.analysisZh
        translateFailed = false
        translateError = ""
        timingsText = "缓存命中，未重跑模型"
        immersiveKind = null
        // 缓存预览落点是调色结果界面；分割线对比是结果页内点图子视图
        screen = if (ViewFlowPolicy.cacheOpensResultScreen()) {
            Screen.Result
        } else {
            Screen.Detail
        }
        toast = "已载入上次调色结果（缓存）"
    }

    /** 首页缓存预览状态与刷新。 */
    var cachedPreviews by remember {
        mutableStateOf<List<ResultCache.Preview>>(emptyList())
    }
    var cachePreviewVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(screen, cachePreviewVersion) {
        if (screen == Screen.Home) {
            cachedPreviews = withContext(Dispatchers.IO) {
                ResultCache.listPreviews(context)
            }
        }
    }

    /**
     * 调色入口先查结果缓存（规格第 15 节）：同图同配置命中直接载入
     * 结果页不重跑；未命中走正常流水线，成功后写缓存。
     */
    fun startRetouchInternal(uri: Uri, forceNoCrop: Boolean = false) {
        if (!ViewFlowPolicy.canStartRetouch(retouchRunning)) {
            toast = "调色任务进行中，可回主页浏览缓存，取消当前任务后才能发起新任务"
            return
        }
        val promptForKey = when (mode) {
            Modes.Mode.Style -> {
                val instruction = if (styleCustom.isNotBlank()) {
                    Modes.convertStyleInput(styleCustom)
                } else {
                    val en = Modes.STYLE_TAGS
                        .firstOrNull { it.first == styleTagZh }?.second
                        ?: "Dreamy Pink"
                    Modes.styleInstructionForTag(en)
                }
                Modes.stylePrompt(instruction)
            }
            Modes.Mode.Param -> Modes.paramPrompt(paramValues)
            else -> SettingsStore.prompt(context)
        }
        scope.launch {
            if (SettingsStore.cacheMaxEntries(context) == 0) {
                startRetouchRun(uri, forceNoCrop, null); return@launch
            }
            val key = withContext(Dispatchers.IO) {
                val (size, modified) = ResultCache.sourceIdentity(context, uri)
                ResultCachePolicy.cacheKey(
                    ResultCachePolicy.KeyInputs(
                        sourceUri = uri.toString(),
                        sourceSize = size,
                        sourceModified = modified,
                        prompt = promptForKey,
                        maskValues = if (mode == Modes.Mode.Param) paramValues else emptyMap(),
                        smartCrop = smartCrop && !forceNoCrop,
                        previewLutSize = SettingsStore.lutPreviewSize(context),
                        translate = SettingsStore.translate(context),
                        weightFingerprint = ResultCache.weightFingerprint(context)
                    )
                )
            }
            val hit = withContext(Dispatchers.IO) { ResultCache.load(context, key) }
            if (hit != null) {
                applyCached(hit)
            } else {
                startRetouchRun(uri, forceNoCrop, key)
            }
        }
    }

    LaunchedEffect(notifPermAnswered) {
        if (notifPermAnswered > 0) {
            pendingStart?.let { (u, f) -> pendingStart = null; startRetouchInternal(u, f) }
        }
    }
    /**
     * 导出图：导出档与预览档不同且 latent 在手时，按导出档重新烘焙套图；
     * 相同档位或无 latent 直接用预览图。返回 (图, 是否为新烘焙图)，
     * 新图用完须 recycle，预览图不可 recycle。重烘失败抛异常由调用方回退。
     */
    suspend fun renderExportBitmap(): Pair<Bitmap, Boolean> {
        val previewBmp = resultBitmap ?: throw IllegalStateException("暂无结果图")
        val exportSize = SettingsStore.lutExportSize(context)
        val latent = resultHeadLatent
        val src = sourceBitmap
        if (exportSize == resultPreviewLutSize || latent == null || src == null) {
            return previewBmp to false
        }
        val bmp = withContext(Dispatchers.Default) {
            RetouchPipeline.renderExport(context, src, latent, exportSize)
        }
        return bmp to true
    }

    fun retryTranslate() {
        if (translating || analysisEn.isBlank()) return
        if (!tryBeginJob("翻译")) return
        applyTaskEvent(TaskStateMachine.Event.Start)
        translating = true
        cancelFlag.set(false)
        val fgsToken = ProcessingService.start(context, com.lanchong.app.data.TranslatePolicy.STAGE_TEXT)
        if (fgsToken == null) {
            toast = "后台保活启动失败，切后台可能被暂停，请尽量留在前台等待"
        }
        val appContext = context.applicationContext
        scope.launch(Dispatchers.Default) {
            var finishedOk = false
            try {
                val zh = AnalysisTranslator.translate(
                    context, analysisEn,
                    isCancelled = { cancelFlag.get() },
                    onStage = { stage -> ProcessingService.update(context, stage) }
                )
                withContext(Dispatchers.Main) {
                    analysisZh = zh
                    translateFailed = false
                    translateError = ""
                    translating = false
                    finishedOk = true
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    translateFailed = true
                    // 翻译器自带中文原因直接用，其余走 ErrorPolicy 中文文案
                    translateError = if (t is TranslateException) {
                        t.message ?: ""
                    } else {
                        ErrorPolicy.present(
                            ErrorPolicy.Stage.Translate, t.javaClass.name, t.message
                        ).message
                    }
                    translating = false
                    toast = "翻译仍失败，可导入专用翻译模型或在设置关闭翻译看英文"
                }
            } finally {
                // 同调色：NonCancellable 保证停服务/放 token/放门必达
                try {
                    withContext(NonCancellable + Dispatchers.Main) {
                        applyTaskEvent(
                            if (finishedOk) TaskStateMachine.Event.Complete
                            else TaskStateMachine.Event.Fail
                        )
                    }
                } finally {
                    ProcessingService.stop(
                        appContext,
                        if (finishedOk) "翻译完成，点开查看" else null,
                        fgsToken
                    )
                    endJob("翻译")
                }
            }
        }
    }

    // v2.0：选图与开始拆分。选图只回首页显示预览，不自动调色；
    // 点底部「开始调色」才走门禁（权重/参数）并启动流水线。
    // 用系统文件选择器（image/*）而非 Photo Picker：NEF 等 RAW 在相册选择器
    // 里多半不露面，文件选择器按 image/* 能选到（image/x-nikon-nef 等）。
    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            // 持久化读权限，进程被杀/重启后仍能读这张图（拿不到也不挡当次使用）
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            pickedUri = uri
            preview = null
            previewFailed = false
            previewNote = null
            savedUri = null
            screen = Screen.Home
        }
    }
    fun launchPicker() {
        pickPhoto.launch(arrayOf("image/*"))
    }
    fun startFromHome() {
        if (!ViewFlowPolicy.canStartRetouch(retouchRunning)) {
            toast = "调色任务进行中，可浏览缓存，取消当前任务后才能发起新任务"
            return
        }
        // 模型门禁优先于选图：未导入时按钮是「去导入模型」，
        // 点击直达模型管理，不能先弹选图选择器（文案行为一致）
        if (!ModelStore.packReady(context, "retouch")) {
            toast = if (ModelStore.manifestIncompatible(context, "retouch")) {
                "权重版本不兼容，请删除调色包后重新下载或导入"
            } else {
                "先导入调色模型，导入后即可开始"
            }
            settingsOpenModels = true
            screen = Screen.Settings
            return
        }
        val uri = pickedUri
        if (uri == null) {
            // 未选图点开始：先选图（选完回首页，再点开始）
            launchPicker()
            return
        }
        if (mode == Modes.Mode.Param &&
            paramValues.values.all { kotlin.math.abs(it) < 0.01f }
        ) {
            toast = "参数全为 0，先拖动滑杆设定目标参数"
            return
        }
        startRetouch(uri)
    }
    /** 结果/失败/已保存页「重新选图」：回首页并打开相册，选完点开始调色。 */

    fun saveResult() {
        if (resultBitmap != null && !saving && tryBeginJob("导出")) {
            saving = true
            scope.launch {
              try {
                // 保存按导出档重新烘焙 LUT 套图（失败回退预览图并提示）
                var exportBmp: Bitmap? = null
                var rebaked = false
                var exportFailed = false
                try {
                    val (bmp, isNew) = renderExportBitmap()
                    exportBmp = bmp; rebaked = isNew
                } catch (e: OutOfMemoryError) {
                    saving = false
                    toast = ErrorPolicy.present(
                        ErrorPolicy.ErrorKind.OutOfMemory
                    ).message
                    return@launch
                } catch (e: Exception) {
                    exportBmp = resultBitmap; exportFailed = true
                }
                val out = exportBmp?.let { bmp ->
                    withContext(Dispatchers.IO) {
                        ImageStore.saveBitmap(context, bmp, jpegQuality, resultExportAsPng)
                    }
                }
                if (rebaked) exportBmp?.recycle()
                saving = false
                if (out != null) {
                    savedUri = out.uri
                    screen = Screen.Saved
                    if (out.fellBack) {
                        toast = "自定义保存目录不可用，已保存到相册 Pictures/懒虫调色"
                    } else if (exportFailed) {
                        toast = "导出档渲染失败，已按预览精度保存"
                    } else if (resultExportCapped) {
                        toast = "原图长边超过 16384，已等比缩小到长边 16384 保存"
                    } else if (resultExportAsPng) {
                        toast = "已按 PNG 保存（保留透明通道）"
                    } else if (false) {
                        toast = ""
                    } else if (out.usedCustomDir) {
                        toast = "已保存到自定义目录"
                    }
                } else {
                    toast = "保存失败，请重试"
                }
              } catch (e: OutOfMemoryError) {
                saving = false
                toast = ErrorPolicy.present(
                    ErrorPolicy.ErrorKind.OutOfMemory
                ).message
              } finally {
                endJob("导出")
              }
            }
        }
    }

    fun repickToHome() {
        screen = Screen.Home
        launchPicker()
    }

    val importFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // 导入占统一互斥门（审计 P1-2）：调色/下载/删除进行中拒绝导入，
        // 防推理途中权重被替换成混版。
        if (uri != null && !importing && tryBeginJob("导入权重")) {
            importing = true
            val mode = importMode
            scope.launch {
                try {
                    val message = withContext(Dispatchers.IO) {
                        if (mode == 3) {
                            val result = ModelStore.importFrameliteZip(context, uri)
                            when {
                                result.error != null -> result.error
                                ModelStore.packReady(context, "framelite") ->
                                    "构图模型导入完成，下次选图先智能构图再调色"
                                result.imported.isEmpty() ->
                                    "构图模型导入失败：zip 里没有找到 FrameLite 模型文件"
                                else ->
                                    "已导入 ${result.imported.size} 个文件，构图模型不完整（需语言+视觉两件套），请重新导入完整 zip"
                            }
                        } else if (mode == 2) {
                            val name = ModelStore.displayName(context, uri)
                            if (name.endsWith(".zip", true)) {
                                val result = ModelStore.importOpusTranslateZip(context, uri)
                                when {
                                    result.error != null -> result.error
                                    ModelStore.packReady(context, "translate") ->
                                        "OPUS-MT 翻译包导入完成，整段翻译约数秒，下次调色生效"
                                    result.imported.isEmpty() ->
                                        "翻译包导入失败：zip 里没有找到 OPUS-MT 模型文件"
                                    else ->
                                        "已导入 ${result.imported.size} 个文件，翻译包不完整，请重新导入完整 zip"
                                }
                            } else {
                                val file = ModelStore.importTranslateModel(context, uri)
                                if (file != null) {
                                    "旧版翻译模型导入完成（${ModelStore.formatSize(file.length())}），下次调色生效"
                                } else {
                                    "翻译模型导入失败：请选择 OPUS-MT 翻译包 .zip（或旧版 .gguf）"
                                }
                            }
                        } else if (mode == 0) {
                            val result = ModelStore.importWeightsZip(context, uri)
                            val stillMissing = ModelStore.missingFiles(context)
                            when {
                                result.error != null -> result.error
                                result.imported.isEmpty() ->
                                    "导入失败：zip 里没有找到 .mnn/.gguf 权重文件"
                                ModelStore.packReady(context, "retouch") ->
                                    "权重包导入完成，全部就绪"
                                stillMissing.isEmpty() ->
                                    "已导入 ${result.imported.size} 个文件，但权重版本不兼容，请删除调色包后重新下载或导入"
                                else ->
                                    "已导入 ${result.imported.size} 个文件，还缺 ${stillMissing.size} 个"
                            }
                        } else {
                            val file = ModelStore.importModel(context, uri)
                            if (file != null) {
                                "已导入 ${file.name}（${ModelStore.formatSize(file.length())}）"
                            } else {
                                "导入失败，请换一个文件重试"
                            }
                        }
                    }
                    toast = message
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OutOfMemoryError) {
                    toast = ErrorPolicy.present(ErrorPolicy.ErrorKind.OutOfMemory).message
                } catch (e: Exception) {
                    // 损坏 zip 等异常全接住（审计 P1-3）：中文文案，不闪退
                    toast = "导入失败：文件损坏或无法读取，原有模型未改动，" +
                        "请确认是完整的权重包后重试"
                } finally {
                    // importing 必复位、互斥门必放（旧实现异常时 importing
                    // 永远 true，导入按钮永久禁用）
                    importing = false
                    modelsVersion++
                    endJob("导入权重")
                }
            }
        }
    }

    // 分析页预览解码（降采样 + EXIF 校正）
    LaunchedEffect(pickedUri) {
        val uri = pickedUri ?: return@LaunchedEffect
        val loaded = try {
            withContext(Dispatchers.IO) { ImageStore.loadPreview(context, uri) }
        } catch (e: OutOfMemoryError) {
            toast = ErrorPolicy.present(ErrorPolicy.ErrorKind.OutOfMemory).message
            null
        } catch (e: Exception) {
            null
        }
        if (pickedUri == uri) {
            preview = loaded?.bitmap
            previewFailed = loaded == null
            previewNote = loaded?.note
        }
    }

    BackHandler(enabled = immersiveKind != null) { immersiveKind = null }
    // 调色进行中返回主页浏览（任务后台继续，不取消）
    BackHandler(enabled = immersiveKind == null && screen == Screen.Analyzing) {
        screen = Screen.Home
    }
    BackHandler(enabled = immersiveKind == null && screen != Screen.Home && screen != Screen.Analyzing) {
        screen = when (screen) {
            Screen.Detail -> Screen.Result
            Screen.Models -> modelsReturn
            else -> Screen.Home
        }
    }

    // 主题防锁死：首帧稳定渲染后清除启动守卫标记（见 SettingsStore）
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(800)
        com.lanchong.app.data.SettingsStore.markLaunchOk(context)
    }
    val palette = paletteFor(appTheme)
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            val darkIcons = immersiveKind == null && palette.darkStatusIcons
            controller.isAppearanceLightStatusBars = darkIcons
            controller.isAppearanceLightNavigationBars = darkIcons
        }
    }
    val bgColor by animateColorAsState(palette.bg,
        androidx.compose.animation.core.tween(400), label = "themeBg")
    CompositionLocalProvider(LocalPalette provides palette) {
    Box(Modifier.fillMaxSize().background(bgColor)) {
        val layer = when {
            immersiveKind != null -> Layer.Immersive
            screen == Screen.Detail && resultBitmap != null -> Layer.Detail
            else -> Layer.Main
        }
        PageHost(
            target = layer,
            order = { listOf(Layer.Main, Layer.Immersive, Layer.Detail).indexOf(it) },
            background = bgColor,
            fillHeight = true
        ) { currentLayer ->
        Box(Modifier.fillMaxSize().background(bgColor)) {
        when (currentLayer) {
        Layer.Immersive -> {
            // 三态：kind=0 未调色只看原图，kind=1 已调色才有对比
            val showResult = ViewFlowPolicy.showResult(immersiveKind)
            val bmp = if (showResult) resultBitmap else preview
            if (bmp != null) {
                ImmersiveScreen(
                    bitmap = bmp,
                    title = when {
                        showResult -> "调色结果"
                        screen == Screen.Analyzing -> "调色进行中"
                        else -> "原图预览"
                    },
                    subtitle = when {
                        showResult -> "调色完成，放大欣赏细节"
                        screen == Screen.Analyzing -> "正在调色中，返回后可继续等待或取消"
                        else -> "选图预览，确认无误后开始调色"
                    },
                    onBack = { immersiveKind = null }
                )
            } else {
                Box(Modifier.fillMaxSize().background(Color.Black))
            }
        }
        Layer.Detail -> {
            DetailScreen(
                resultBitmap = resultBitmap!!,
                sourceBitmap = sourceBitmap,
                originalBitmap = originalBitmap,
                sourceLabel = "调色前",
                sharing = sharing,
                onBack = { screen = Screen.Result },
                onImageClick = { immersiveKind = 1 },
                onSave = { saveResult() },
                saving = saving,
                onRegrade = { screen = Screen.Home },
                onShare = {
                    if (resultBitmap != null && !sharing && tryBeginJob("导出")) {
                        sharing = true
                        scope.launch {
                          try {
                            // 分享按导出档重烘（失败回退预览图并提示）
                            var exportBmp: Bitmap? = null
                            var rebaked = false
                            var exportFailed = false
                            try {
                                val (bmp, isNew) = renderExportBitmap()
                                exportBmp = bmp; rebaked = isNew
                            } catch (e: OutOfMemoryError) {
                                // OOM 不回退硬撑：中文文案提示，不闪退
                                sharing = false
                                toast = ErrorPolicy.present(
                                    ErrorPolicy.ErrorKind.OutOfMemory
                                ).message
                                return@launch
                            } catch (e: Exception) {
                                exportBmp = resultBitmap; exportFailed = true
                            }
                            val intent = exportBmp?.let { bmp ->
                                withContext(Dispatchers.IO) {
                                    ImageStore.shareBitmapIntent(context, bmp, jpegQuality, resultExportAsPng)
                                }
                            }
                            if (rebaked) exportBmp?.recycle()
                            sharing = false
                            if (exportFailed && intent != null) {
                                toast = "导出档渲染失败，已按预览精度分享"
                            }
                            if (intent != null) {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent.createChooser(intent, "分享照片")
                                    )
                                }.onFailure { toast = "没有可用的分享应用" }
                            } else {
                                toast = "分享准备失败，请重试"
                            }
                          } catch (e: OutOfMemoryError) {
                            sharing = false
                            toast = ErrorPolicy.present(
                                ErrorPolicy.ErrorKind.OutOfMemory
                            ).message
                          } finally {
                            endJob("导出")
                          }
                        }
                    }
                }
            )
        }
        Layer.Main -> Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(mainScrollState)
                .padding(vertical = 16.dp)
                // 横屏限宽居中，避免卡片被拉满全宽
                .widthIn(max = 720.dp)
                .align(Alignment.TopCenter)
        ) {
            PageHost(
                target = screen,
                order = { listOf(Screen.Home, Screen.Analyzing, Screen.Result,
                    Screen.Saved, Screen.Failed, Screen.Settings, Screen.Models, Screen.Detail).indexOf(it) },
                background = palette.bg
            ) { currentScreen ->
            Column(Modifier.fillMaxWidth().background(palette.bg)
                .padding(horizontal = if (currentScreen == Screen.Settings) 15.dp else 20.dp)) {
            when (currentScreen) {
                Screen.Home -> HomeScreen(
                    missing = missing,
                    retouchReady = retouchReady,
                    retouchIncompatible = retouchIncompatible,
                    hasPhoto = pickedUri != null,
                    preview = preview,
                    previewFailed = previewFailed,
                    previewNote = previewNote,
                    smartCropHint = remember(modelsVersion, smartCrop) {
                        when {
                            !smartCrop -> "智能构图：关（直接调色，可在设置打开）"
                            ModelStore.packReady(context, "framelite") ->
                                "智能构图：开（先构图裁剪再调色）"
                            else -> "智能构图：开，但构图模型未导入，本次将跳过裁剪（设置可导入）"
                        }
                    },
                    mode = mode,
                    onModeSelect = { mode = it },
                    styleTagZh = styleTagZh,
                    onStyleTag = { styleTagZh = it; styleCustom = "" },
                    styleCustom = styleCustom,
                    onStyleCustom = { styleCustom = it },
                    paramValues = paramValues,
                    onParamChange = { key, value ->
                        paramValues = paramValues + (key to value)
                    },
                    mixerExpanded = mixerExpanded,
                    onToggleMixer = { mixerExpanded = !mixerExpanded },
                    onParamReset = { paramValues = emptyMap() },
                    cachedPreviews = cachedPreviews,
                    onOpenCached = { key ->
                        scope.launch {
                            val hit = withContext(Dispatchers.IO) {
                                ResultCache.load(context, key)
                            }
                            if (hit != null) applyCached(hit)
                            else {
                                toast = "缓存已失效，已刷新列表"
                                cachePreviewVersion++
                            }
                        }
                    },
                    onDeleteCached = { key ->
                        scope.launch {
                            withContext(Dispatchers.IO) { ResultCache.delete(context, key) }
                            cachePreviewVersion++
                        }
                    },
                    onPickPhoto = { launchPicker() },
                    onPhotoClick = { immersiveKind = 0 },
                    onStart = { startFromHome() },
                    retouchRunning = retouchRunning,
                    stageText = stageText,
                    elapsedSec = elapsedSec,
                    hasPendingResult = pendingResult != null,
                    onOpenTask = { screen = Screen.Analyzing },
                    onOpenPendingResult = {
                        pendingResult?.let { done ->
                            pendingResult = null
                            applyCompletedResult(done)
                            immersiveKind = null
                            screen = if (ViewFlowPolicy.finishOpensCompare(compareOnFinish)) {
                                Screen.Detail
                            } else {
                                Screen.Result
                            }
                        }
                    },
                    onSettings = { settingsOpenModels = false; screen = Screen.Settings }
                )
                Screen.Analyzing -> AnalyzingScreen(
                    preview = taskPreview ?: preview,
                    previewFailed = previewFailed,
                    stageText = if (cancelling) "正在取消…" else stageText,
                    elapsedSec = elapsedSec,
                    streamText = streamText,
                    translateEnabled = translateEnabled,
                    cancelling = cancelling,
                    onBackHome = { screen = Screen.Home },
                    onImageClick = { immersiveKind = 0 },
                    onCancel = {
                        // 只有 Running 可取消；重复点取消非法迁移直接忽略
                        if (TaskStateMachine.canCancel(taskStateHolder.state) &&
                            applyTaskEvent(TaskStateMachine.Event.CancelRequest)
                        ) {
                            cancelling = true
                            cancelFlag.set(true)
                            ProcessingService.update(context, "正在取消…")
                        }
                    }
                )
                Screen.Result -> ResultScreen(
                    resultBitmap = resultBitmap,
                    analysisEn = analysisEn,
                    analysisZh = analysisZh,
                    translateFailed = translateFailed,
                    translateError = translateError,
                    translating = translating,
                    onRetryTranslate = { retryTranslate() },
                    timingsText = timingsText,
                    translateEnabled = translateEnabled,
                    cropApplied = cropApplied,
                    cropAreaRatio = cropAreaRatio,
                    cropNote = cropNote,
                    exportCapped = resultExportCapped,
                    onRerunNoCrop = {
                        pickedUri?.let { startRetouch(it, forceNoCrop = true) }
                    },
                    onImageClick = { screen = Screen.Detail },
                    onCopy = {
                        val text = if (translateEnabled) analysisZh else analysisEn
                        if (text.isNotBlank()) {
                            clipboard.setText(AnnotatedString(text))
                            toast = "已复制"
                        } else {
                            toast = "暂无可复制的分析文本"
                        }
                    },
                    saving = saving,
                    onSave = { saveResult() },
                    onRepick = { repickToHome() },
                    onHome = { screen = Screen.Home }
                )
                Screen.Failed -> FailedScreen(
                    message = errorMsg,
                    action = errorAction,
                    onRetry = {
                        val uri = pickedUri
                        if (uri != null) startRetouch(uri) else screen = Screen.Home
                    },
                    onRepick = { repickToHome() },
                    onModels = { settingsOpenModels = true; screen = Screen.Settings },
                    onHome = { screen = Screen.Home }
                )
                Screen.Saved -> SavedScreen(
                    onAgain = { repickToHome() },
                    onShare = {
                        savedUri?.let { uri ->
                            runCatching {
                                context.startActivity(
                                    android.content.Intent.createChooser(
                                        ImageStore.shareIntent(uri), "分享照片"
                                    )
                                )
                            }.onFailure { toast = "没有可用的分享应用" }
                        }
                    },
                    onHome = { screen = Screen.Home }
                )
                Screen.Models -> ModelsScreen(
                    modelFiles = modelFiles,
                    missing = missing,
                    retouchReady = retouchReady,
                    retouchIncompatible = retouchIncompatible,
                    modelsPath = remember(modelsVersion) {
                        ModelStore.modelsDir(context).absolutePath
                    },
                    importing = importing,
                    onImportZip = {
                        importMode = 0
                        importFile.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onImportSingle = {
                        importMode = 1
                        importFile.launch(arrayOf("*/*"))
                    },
                    onDelete = { file ->
                        // 删除占统一互斥门（审计 P1-2）
                        if (tryBeginJob("删除权重")) {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        ModelStore.deleteModelFile(context, file)
                                    }
                                    toast = "已删除 ${file.name}"
                                } finally {
                                    modelsVersion++
                                    endJob("删除权重")
                                }
                            }
                        }
                    },
                    onBack = { screen = modelsReturn }
                )
                Screen.Settings -> SettingsScreen(
                    openModelsInitially = settingsOpenModels,
                    appTheme = appTheme,
                    onThemeChange = { value ->
                        appTheme = value
                        SettingsStore.setTheme(context, value.key)
                    },
                    missing = missing,
                    retouchReady = retouchReady,
                    retouchIncompatible = retouchIncompatible,
                    modelFiles = modelFiles,
                    importing = importing,
                    onImportZip = {
                        importMode = 0
                        importFile.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onImportSingle = {
                        importMode = 1
                        importFile.launch(arrayOf("*/*"))
                    },
                    onManageModels = { modelsReturn = Screen.Settings; screen = Screen.Models },
                    onDeleteRetouchModel = {
                        if (tryBeginJob("删除权重")) {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        ModelStore.deleteRetouchModel(context)
                                    }
                                    toast = "已删除调色包，重新下载或导入后可继续调色"
                                } finally {
                                    modelsVersion++
                                    endJob("删除权重")
                                }
                            }
                        }
                    },
                    onModelDownloaded = { pack ->
                        modelsVersion++
                        toast = "${pack.title}下载完成，已就绪"
                    },
                    smartCropEnabled = smartCrop,
                    onSmartCropChange = { value ->
                        smartCrop = value
                        SettingsStore.setSmartCrop(context, value)
                    },
                    compareOnFinish = compareOnFinish,
                    onCompareOnFinishChange = { value ->
                        compareOnFinish = value
                        SettingsStore.setCompareOnFinish(context, value)
                    },
                    frameliteReady = remember(modelsVersion) {
                        ModelStore.packReady(context, "framelite")
                    },
                    frameliteBytes = remember(modelsVersion) {
                        ModelStore.frameliteBytes(context)
                    },
                    onImportFrameliteModel = {
                        importMode = 3
                        importFile.launch(arrayOf("*/*"))
                    },
                    onDeleteFrameliteModel = {
                        if (tryBeginJob("删除权重")) {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        ModelStore.deleteFrameliteModel(context)
                                    }
                                    toast = "已删除构图模型，之后不裁剪直接调色"
                                } finally {
                                    modelsVersion++
                                    endJob("删除权重")
                                }
                            }
                        }
                    },
                    promptText = promptText,
                    onSavePrompt = { value ->
                        // 保存前预算检查（审计 P1-7）：超长不落盘，免得
                        // 每次调色都在开始时被拦才发现
                        if (!PromptBudget.withinBudget(value)) {
                            toast = "提示词太长（估算超过模型上下文预算），请缩短后再保存"
                        } else {
                            SettingsStore.setPrompt(context, value)
                            promptText = SettingsStore.prompt(context)
                            toast = "提示词已保存，下次调色生效"
                        }
                    },
                    onResetPrompt = {
                        SettingsStore.resetPrompt(context)
                        promptText = SettingsStore.DEFAULT_PROMPT
                        toast = "已恢复默认提示词"
                    },
                    translateEnabled = translateEnabled,
                    onTranslateChange = { value ->
                        translateEnabled = value
                        SettingsStore.setTranslate(context, value)
                    },
                    translateModelDesc = remember(modelsVersion) {
                        AnalysisTranslator.activeModelDesc(context)
                    },
                    hasTranslateModel = remember(modelsVersion) {
                        AnalysisTranslator.hasDedicatedModel(context)
                    },
                    onImportTranslateModel = {
                        importMode = 2
                        importFile.launch(arrayOf("*/*"))
                    },
                    onDeleteTranslateModel = {
                        if (tryBeginJob("删除权重")) {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        ModelStore.deleteTranslateModel(context)
                                    }
                                    toast = "已删除专用翻译模型，改用调色大脑翻译（慢）"
                                } finally {
                                    modelsVersion++
                                    endJob("删除权重")
                                }
                            }
                        }
                    },
                    lutPreviewSize = lutPreviewSize,
                    onLutPreviewChange = { value ->
                        lutPreviewSize = value
                        SettingsStore.setLutPreviewSize(context, value)
                    },
                    lutExportSize = lutExportSize,
                    onLutExportChange = { value ->
                        lutExportSize = value
                        SettingsStore.setLutExportSize(context, value)
                    },
                    jpegQuality = jpegQuality,
                    onQualityChange = { value ->
                        jpegQuality = value
                        SettingsStore.setJpegQuality(context, value)
                    },
                    onBack = { screen = Screen.Home }
                )
                Screen.Detail -> Unit // 全屏详情在上方单独渲染
            }
            }
            }
            Spacer(Modifier.height(24.dp))
        }
        }
        }
        }

        toast?.let { msg ->
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(20.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (LocalPalette.current.darkStatusIcons) Ink else SegIndicator)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(msg, color = Color.White, fontSize = 14.sp)
            }
        }
    }
    }
}

// ---------- 通用组件 ----------

@Composable
internal fun CardBox(
    modifier: Modifier = Modifier,
    bg: Color? = null,
    borderColor: Color = Line,
    contentPadding: androidx.compose.ui.unit.Dp = 18.dp,
    content: @Composable () -> Unit
) {
    val palette = LocalPalette.current
    val transitioning = LocalPageTransitionRunning.current
    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (transitioning) Modifier
                else Modifier.shadow(2.dp, RoundedCornerShape(28.dp), clip = false)
            )
            .clip(RoundedCornerShape(28.dp))
            .background(bg ?: palette.card)
            .padding(contentPadding)
    ) { content() }
}

@Composable
internal fun Chip(text: String, bg: Color, ink: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) { Text(text, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun rememberPressScale(interaction: MutableInteractionSource): Float {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 600f),
        label = "pressScale"
    )
    return scale
}

@Composable
internal fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = Modifier.fillMaxWidth().height(54.dp).scale(rememberPressScale(interaction)),
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Primary)
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
internal fun SecondaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = modifier.fillMaxWidth().height(54.dp).scale(rememberPressScale(interaction)),
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(containerColor = CardColor, contentColor = Ink)
    ) { Text(text, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun PhotoCard(
    bitmap: Bitmap?,
    failed: Boolean,
    emptyText: String,
    onClick: (() -> Unit)? = null
) {
    CardBox {
        when {
            bitmap != null -> Box {
                val hazeState = remember { HazeState() }
                val transitioning = LocalPageTransitionRunning.current
                Box(if (transitioning) Modifier else Modifier.haze(state = hazeState)) {
                androidx.compose.animation.Crossfade(
                    targetState = bitmap,
                    animationSpec = androidx.compose.animation.core.tween(350),
                    label = "photoCrossfade"
                ) { bmp ->
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = "照片",
                        modifier = Modifier.fillMaxWidth()
                            .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                            .clip(RoundedCornerShape(20.dp))
                            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
                        contentScale = ContentScale.Fit)
                }
                }
                Box(Modifier.align(Alignment.BottomStart).padding(10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .then(
                        if (transitioning) Modifier.background(Color.White.copy(alpha = 0.55f))
                        else Modifier.hazeChild(state = hazeState) {
                            backgroundColor = Color.White.copy(alpha = 0.35f)
                            blurRadius = 16.dp
                        }
                    )
                    .padding(horizontal = 11.dp, vertical = 5.dp)) {
                    Text("${bitmap.width}×${bitmap.height}", color = Ink,
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            failed -> Box(
                Modifier.fillMaxWidth().height(220.dp),
                contentAlignment = Alignment.Center
            ) { Text("这张照片无法预览（格式不受支持）", color = Muted, fontSize = 14.sp) }
            else -> Box(
                Modifier.fillMaxWidth().height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Primary)
                    Spacer(Modifier.height(10.dp))
                    Text(emptyText, color = Muted, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
internal fun TopBar(title: String, onBack: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("‹ 返回", color = Primary, fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
        }
        Text(title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

// ---------- 首页 ----------

/** HyperOS 胶囊分段控件：白色指示器弹簧滑动（Folme 阻尼约 0.8 轻微过冲）。 */
@Composable
private fun ModeSegmented(mode: Modes.Mode, onModeSelect: (Modes.Mode) -> Unit) {
    val modes = listOf(Modes.Mode.Auto, Modes.Mode.Style, Modes.Mode.Param)
    val index = modes.indexOf(mode).coerceAtLeast(0)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
        .background(SegBg).padding(4.dp)) {
        val fraction by animateFloatAsState(
            targetValue = index.toFloat(),
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
            label = "segmentedPill")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val segWidth = maxWidth / 3
            Box(Modifier.offset { IntOffset((segWidth * fraction).roundToPx(), 0) }
                .width(segWidth).height(42.dp)
                .shadow(2.dp, RoundedCornerShape(999.dp), clip = false)
                .clip(RoundedCornerShape(999.dp)).background(SegIndicator))
            Row(Modifier.fillMaxWidth()) {
                modes.forEach { m ->
                    val selected = m == mode
                    val ink by animateColorAsState(if (selected) Ink else Muted,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 500f),
                        label = "segmentedInk")
                    Box(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(999.dp))
                        // 按下瞬间切换（HyperOS 跟手感），不等松手
                        .pointerInput(m) { detectTapGestures(onPress = { onModeSelect(m) }) },
                        contentAlignment = Alignment.Center) {
                        Text(m.label, color = ink, fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(mode.desc, color = Muted, fontSize = 13.sp)
}

@Composable
private fun HomeScreen(
    missing: List<Triple<String, String, Long>>,
    retouchReady: Boolean,
    retouchIncompatible: Boolean,
    hasPhoto: Boolean,
    preview: Bitmap?,
    previewFailed: Boolean,
    previewNote: String?,
    smartCropHint: String,
    mode: Modes.Mode,
    onModeSelect: (Modes.Mode) -> Unit,
    styleTagZh: String?,
    onStyleTag: (String) -> Unit,
    styleCustom: String,
    onStyleCustom: (String) -> Unit,
    paramValues: Map<String, Float>,
    onParamChange: (String, Float) -> Unit,
    mixerExpanded: Boolean,
    onToggleMixer: () -> Unit,
    onParamReset: () -> Unit,
    cachedPreviews: List<ResultCache.Preview>,
    onOpenCached: (String) -> Unit,
    onDeleteCached: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onPhotoClick: () -> Unit,
    onStart: () -> Unit,
    retouchRunning: Boolean = false,
    stageText: String = "",
    elapsedSec: Int = 0,
    hasPendingResult: Boolean = false,
    onOpenTask: () -> Unit = {},
    onOpenPendingResult: () -> Unit = {},
    onSettings: () -> Unit
) {
    TopBar("懒虫调色") {
        TextButton(onClick = onSettings) { Text("设置", color = Primary, fontSize = 15.sp) }
    }
    Text("AI 智能调色 · 纯离线，照片不出手机", color = Muted, fontSize = 14.sp)
    Spacer(Modifier.height(16.dp))
    if (retouchRunning || hasPendingResult) {
        CardBox(bg = ChipBg) {
            Column(
                Modifier.fillMaxWidth().clickable {
                    if (hasPendingResult) onOpenPendingResult() else onOpenTask()
                }
            ) {
                Text(
                    if (hasPendingResult) "调色完成，点这里查看结果"
                    else "调色进行中：$stageText",
                    color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (hasPendingResult) "结果已暂存，不会覆盖你正在浏览的缓存。"
                    else "已运行 ${elapsedSec} 秒，可浏览缓存；取消当前任务后才能发起新任务。点这里回任务页。",
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    // 顶部选图区：点击选图，选完显示预览（等比完整不拉伸），点预览更换
    Text("选择照片", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .then(
                if (LocalPageTransitionRunning.current) Modifier
                else Modifier.shadow(2.dp, RoundedCornerShape(28.dp), clip = false)
            )
            .clip(RoundedCornerShape(28.dp))
            .background(CardColor)
            .clickable { onPickPhoto() }
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            preview != null -> Box(contentAlignment = Alignment.TopEnd) {
                val hazeState = remember { HazeState() }
                val transitioning = LocalPageTransitionRunning.current
                Box(if (transitioning) Modifier else Modifier.haze(state = hazeState)) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = "已选照片",
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onPhotoClick() },
                    contentScale = ContentScale.Fit
                )
                }
                Box(
                    Modifier
                        .padding(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onPickPhoto() }
                        .then(
                            if (transitioning) Modifier.background(Color.White.copy(alpha = 0.55f))
                            else Modifier.hazeChild(state = hazeState) {
                                backgroundColor = Color.White.copy(alpha = 0.35f)
                                blurRadius = 16.dp
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("更换照片", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            hasPhoto && previewFailed -> Column(
                Modifier.fillMaxWidth().height(200.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("这张照片无法预览（格式不受支持）", color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text("点击重新选择", color = Primary, fontSize = 14.sp)
            }
            hasPhoto -> Column(
                Modifier.fillMaxWidth().height(200.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(color = Primary)
                Spacer(Modifier.height(10.dp))
                Text("读取照片中…", color = Muted, fontSize = 14.sp)
            }
            else -> Column(
                Modifier.fillMaxWidth().height(200.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("＋", color = Primary, fontSize = 36.sp, fontWeight = FontWeight.Light)
                Spacer(Modifier.height(8.dp))
                Text(
                    "点击选择照片", color = Primary,
                    fontSize = 16.sp, fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "支持 JPEG/PNG/HEIC 与 NEF 等 RAW，不会预先申请任何权限",
                    color = Muted, fontSize = 13.sp
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (previewNote != null) {
        Text(previewNote, color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
    }
    Text(smartCropHint, color = Muted, fontSize = 13.sp)

    Spacer(Modifier.height(18.dp))
    Text("调色模式", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    ModeSegmented(mode, onModeSelect)

    // 面板常驻组合（不随切换销毁重建）：首次组合成本只付一次，
    // 切换只做高度+透明度动画，避免与指示器弹簧同帧抢主线程造成卡顿。
    val styleAlpha by animateFloatAsState(
        if (mode == Modes.Mode.Style) 1f else 0f,
        spring(dampingRatio = 0.9f, stiffness = 500f), label = "styleAlpha")
    val paramAlpha by animateFloatAsState(
        if (mode == Modes.Mode.Param) 1f else 0f,
        spring(dampingRatio = 0.9f, stiffness = 500f), label = "paramAlpha")
    Column(Modifier.animateContentSize(spring(dampingRatio = 0.9f, stiffness = 380f))) {
        // 两面板始终组合、只改高度与透明度：切换零重建成本
        Box(Modifier.alpha(styleAlpha)
            .then(if (mode == Modes.Mode.Style) Modifier.padding(top = 16.dp)
                  else Modifier.height(0.dp))) {
            StylePanel(styleTagZh, onStyleTag, styleCustom, onStyleCustom)
        }
        Box(Modifier.alpha(paramAlpha)
            .then(if (mode == Modes.Mode.Param) Modifier.padding(top = 16.dp)
                  else Modifier.height(0.dp))) {
            ParamPanel(
                paramValues, onParamChange, mixerExpanded, onToggleMixer, onParamReset
            )
        }
    }

    Spacer(Modifier.height(20.dp))
    // 底部主按钮：未选图点击先选图；权重不齐点击跳设置导入
    PrimaryButton(
        when {
            retouchRunning -> "调色进行中…"
            retouchIncompatible -> "权重版本不兼容，去处理模型"
            !retouchReady -> "去导入模型"
            else -> "开始调色"
        },
        enabled = ViewFlowPolicy.canStartRetouch(retouchRunning),
        onClick = onStart
    )
    Spacer(Modifier.height(12.dp))
    Text(
        when {
            retouchRunning ->
                "当前调色任务后台继续，可选新图、浏览缓存；取消当前任务后才能发起新任务。"
            retouchIncompatible ->
                "调色权重文件齐全但版本不兼容，请到设置删除调色包后重新下载或导入。"
            !retouchReady -> "调色权重不完整，导入后即可开始。单张约需几十秒（真机为准）。"
            !hasPhoto -> "先选一张照片，再点开始调色。单张约需几十秒（真机为准）。"
            else -> "单张约需几十秒（真机为准），全程纯离线在本机计算。"
        },
        color = Muted, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth()
    )
    // 已缓存预览在调色区下方，不占首页顶部
    Spacer(Modifier.height(20.dp))
    if (cachedPreviews.isNotEmpty()) {
        Text("已缓存的调色结果", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(cachedPreviews.size) { i ->
                val pv = cachedPreviews[i]
                Column(Modifier.width(92.dp)) {
                    Box {
                        Image(
                            bitmap = pv.thumb.asImageBitmap(),
                            contentDescription = "已缓存调色结果",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.size(92.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onOpenCached(pv.key) }
                        )
                        Text(
                            "✕", color = Color.White, fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.TopEnd)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.Black.copy(alpha = 0.45f))
                                .clickable { onDeleteCached(pv.key) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                            .format(java.util.Date(pv.cachedAtMs)),
                        color = Muted, fontSize = 11.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

}

// ---------- 分析中 ----------

@Composable
private fun AnalyzingScreen(
    preview: Bitmap?,
    previewFailed: Boolean,
    stageText: String,
    elapsedSec: Int,
    streamText: String,
    translateEnabled: Boolean,
    cancelling: Boolean,
    onBackHome: () -> Unit = {},
    onImageClick: () -> Unit,
    onCancel: () -> Unit
) {
    TopBar("正在调色", onBack = onBackHome)
    Spacer(Modifier.height(12.dp))
    PhotoCard(
        preview, previewFailed, "读取照片中…",
        onClick = if (preview != null) onImageClick else null
    )
    Spacer(Modifier.height(20.dp))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Primary, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(14.dp))
        Text(stageText, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Text(
            "实际运行耗时 ${elapsedSec} 秒 · 切后台/黑屏也会继续 · 纯离线在本机计算",
            color = Muted, fontSize = 13.sp
        )
    }
    if (streamText.isNotBlank()) {
        Spacer(Modifier.height(16.dp))
        CardBox {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("分析说明", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    Chip("英文生成中", ChipBg, Primary)
                }
                Spacer(Modifier.height(10.dp))
                val cleaned = remember(streamText) { RetouchPipeline.cleanAnalysis(streamText) }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(cleaned, color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (translateEnabled) "分析完成后将自动替换为中文。"
                    else "已关闭翻译，完成后保留英文（设置里可改）。",
                    color = Muted, fontSize = 12.sp
                )
            }
        }
    }
    Spacer(Modifier.height(24.dp))
    SecondaryButton("返回主页（后台继续）", onClick = onBackHome)
    Spacer(Modifier.height(12.dp))
    SecondaryButton(if (cancelling) "取消中…" else "取消任务", enabled = !cancelling, onClick = onCancel)
}

// ---------- 结果页（只显示调色结果图；对比只在详情分界线模式） ----------

@Composable
private fun ResultScreen(
    resultBitmap: Bitmap?,
    analysisEn: String,
    analysisZh: String,
    translateFailed: Boolean,
    translateError: String = "",
    translating: Boolean,
    onRetryTranslate: () -> Unit,
    timingsText: String,
    translateEnabled: Boolean,
    cropApplied: Boolean,
    cropAreaRatio: Float?,
    cropNote: String?,
    exportCapped: Boolean = false,
    onRerunNoCrop: () -> Unit,
    onImageClick: () -> Unit,
    onCopy: () -> Unit,
    saving: Boolean,
    onSave: () -> Unit,
    onRepick: () -> Unit,
    onHome: () -> Unit
) {
    TopBar("调色结果", onBack = onHome)
    Spacer(Modifier.height(12.dp))
    PhotoCard(
        resultBitmap, failed = false, emptyText = "结果生成中…",
        onClick = if (resultBitmap != null) onImageClick else null
    )
    if (resultBitmap != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            "点击图片分界线对比调色前后，对比页单击图片沉浸看图。",
            color = Muted, fontSize = 13.sp
        )
    }
    if (timingsText.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text("耗时：$timingsText", color = Muted, fontSize = 12.sp)
    }
    if (exportCapped) {
        Spacer(Modifier.height(4.dp))
        Text(
            "原图长边超过 16384，导出已等比缩小到长边 16384。",
            color = Muted, fontSize = 12.sp
        )
    }
    // 智能构图标注：保留比例 / 未导入 / 失败原因（开关关时不显示）
    if (cropApplied && cropAreaRatio != null) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("智能构图", ChipBg, Primary)
            Spacer(Modifier.width(8.dp))
            Text(
                "已先构图再调色，保留画面 ${(cropAreaRatio * 100).toInt()}%",
                color = Ink, fontSize = 13.sp
            )
        }
        // 激进框兜底：保留面积 <20% 提示可不用裁重跑（不改持久化开关）
        if (cropAreaRatio < 0.20f) {
            Spacer(Modifier.height(10.dp))
            CardBox(bg = AmberBg, borderColor = AmberLine) {
                Column {
                    Text(
                        "这次构图裁得比较狠，只保留了原图 ${(cropAreaRatio * 100).toInt()}% 的画面。" +
                            "如果觉得裁过头，可以不用裁剪重新调色。",
                        color = AmberInk, fontSize = 14.sp, lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("不用裁剪重新调色", onClick = onRerunNoCrop)
                }
            }
        }
    } else if (cropNote != null) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("智能构图", AmberBg, AmberInk)
            Spacer(Modifier.width(8.dp))
            Text(cropNote, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }

    Spacer(Modifier.height(16.dp))
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("分析说明", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                if (translateEnabled) Chip("中文", ChipBg, Primary)
                else Chip("英文", SegBg, Muted)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCopy) { Text("复制", color = Primary, fontSize = 14.sp) }
            }
            Spacer(Modifier.height(12.dp))
            // 分析已完成：翻译开启时整段只显示中文（零英文），失败显示重试，
            // 绝不展示半英半中乱译；关闭翻译才显示英文原文（用户主动选择）。
            when {
                analysisEn.isBlank() && analysisZh.isBlank() -> Text(
                    "本次无文字分析。点图片可分界线对比调色前后，单击图片沉浸看图。",
                    color = Ink, fontSize = 15.sp, lineHeight = 23.sp
                )
                !translateEnabled -> SelectionContainer {
                    Text(analysisEn, color = Ink, fontSize = 15.sp, lineHeight = 23.sp)
                }
                translating -> Text(
                    "翻译分析中…", color = Muted, fontSize = 15.sp, lineHeight = 23.sp
                )
                translateFailed || analysisZh.isBlank() -> Column {
                    Text(
                        "翻译失败。调色结果不受影响，可重试翻译，" +
                            "或到设置导入专用翻译模型后再试；" +
                            "也可在设置里关闭翻译查看英文原文。" +
                            if (translateError.isNotBlank()) "\n原因：" + translateError else "",
                        color = AmberInk, fontSize = 14.sp, lineHeight = 21.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("重试翻译", onClick = onRetryTranslate)
                }
                else -> SelectionContainer {
                    Text(analysisZh, color = Ink, fontSize = 15.sp, lineHeight = 23.sp)
                }
            }
        }
    }

    Spacer(Modifier.height(20.dp))
    PrimaryButton(if (saving) "保存中…" else "保存副本", enabled = !saving, onClick = onSave)
    Spacer(Modifier.height(6.dp))
    Text("保存到 Pictures/懒虫调色，不覆盖原图。", color = Muted, fontSize = 13.sp)
    Spacer(Modifier.height(12.dp))
    SecondaryButton("重新选图", onClick = onRepick)
}

// ---------- 失败 ----------

@Composable
private fun FailedScreen(
    message: String,
    action: ErrorPolicy.ExitAction,
    onRetry: () -> Unit,
    onRepick: () -> Unit,
    onModels: () -> Unit,
    onHome: () -> Unit
) {
    TopBar("调色失败", onBack = onHome)
    Spacer(Modifier.height(16.dp))
    CardBox(bg = AmberBg, borderColor = AmberLine) {
        Column {
            Text("这张照片没能完成调色", color = AmberInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Text(message, color = AmberInk, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    // 主按钮按 ErrorPolicy 出口动作渲染（审计 P1-5）：重试同图 /
    // 换图 / 去设置下载导入 / 删除重下（去设置）/ 回首页看原图
    val (primaryLabel, primaryAction) = when (action) {
        ErrorPolicy.ExitAction.Retry -> "重试调色" to onRetry
        ErrorPolicy.ExitAction.RepickPhoto -> "重新选图" to onRepick
        ErrorPolicy.ExitAction.OpenSettings -> "去设置（下载/导入模型）" to onModels
        ErrorPolicy.ExitAction.DeleteAndRedownload -> "去设置删除后重新下载" to onModels
        ErrorPolicy.ExitAction.FallbackPreview -> "回首页看原图预览" to onHome
        ErrorPolicy.ExitAction.Dismiss -> "回首页" to onHome
    }
    PrimaryButton(primaryLabel, onClick = primaryAction)
    if (action != ErrorPolicy.ExitAction.RepickPhoto) {
        Spacer(Modifier.height(12.dp))
        SecondaryButton("重新选图", onClick = onRepick)
    }
    if (action != ErrorPolicy.ExitAction.OpenSettings &&
        action != ErrorPolicy.ExitAction.DeleteAndRedownload
    ) {
        Spacer(Modifier.height(12.dp))
        SecondaryButton("设置（导入模型）", onClick = onModels)
    }
    if (action != ErrorPolicy.ExitAction.Dismiss &&
        action != ErrorPolicy.ExitAction.FallbackPreview
    ) {
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) {
            Text("回首页", color = Primary, fontSize = 15.sp)
        }
    }
}

// ---------- 已保存 ----------

@Composable
private fun SavedScreen(onAgain: () -> Unit, onShare: () -> Unit, onHome: () -> Unit) {
    Spacer(Modifier.height(48.dp))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(ChipGreenBg),
            contentAlignment = Alignment.Center
        ) { Text("✓", color = Green, fontSize = 36.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(16.dp))
        Text("已保存", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "调色结果副本已存入 Pictures/懒虫调色，原图未改动。",
            color = Muted, fontSize = 14.sp, lineHeight = 21.sp
        )
    }
    Spacer(Modifier.height(32.dp))
    PrimaryButton("再选一张", onClick = onAgain)
    Spacer(Modifier.height(12.dp))
    SecondaryButton("分享", onClick = onShare)
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = onHome, modifier = Modifier.fillMaxWidth()) {
        Text("回首页", color = Primary, fontSize = 15.sp)
    }
}

// ---------- 模型管理 ----------

@Composable
private fun ModelsScreen(
    modelFiles: List<File>,
    missing: List<Triple<String, String, Long>>,
    retouchReady: Boolean,
    retouchIncompatible: Boolean,
    modelsPath: String,
    importing: Boolean,
    onImportZip: () -> Unit,
    onImportSingle: () -> Unit,
    onDelete: (File) -> Unit,
    onBack: () -> Unit
) {
    TopBar("模型管理", onBack = onBack)
    Spacer(Modifier.height(12.dp))
    CardBox {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("权重状态", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                when {
                    retouchReady -> Chip("全部就绪", ChipGreenBg, Green)
                    retouchIncompatible -> Chip("版本不兼容", AmberBg, AmberInk)
                    else -> Chip("缺 ${missing.size} 个文件", AmberBg, AmberInk)
                }
            }
            Spacer(Modifier.height(12.dp))
            ModelStore.REQUIRED.forEach { (name, label, approx) ->
                val present = missing.none { it.first == name }
                val file = modelFiles.firstOrNull { it.name == name }
                    ?: if (name == ModelStore.GGUF_Q8) {
                        modelFiles.firstOrNull { it.name.endsWith(".gguf", true) }
                    } else null
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (present) "✓" else "✗",
                        color = if (present) Green else Red,
                        fontSize = 15.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("$label · $name", color = Ink, fontSize = 13.sp, lineHeight = 18.sp)
                        Text(
                            if (file != null) ModelStore.formatSize(file.length())
                            else "缺失（约 ${ModelStore.formatSize(approx)}）",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("存放目录", color = Muted, fontSize = 12.sp)
            SelectionContainer {
                Text(modelsPath, color = Ink, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }

    Spacer(Modifier.height(20.dp))
    PrimaryButton(
        if (importing) "导入中…（大文件请稍候）" else "导入权重包 zip（一键）",
        enabled = !importing,
        onClick = onImportZip
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "选择 lanchong-weights-q8.zip（约 807 MB），自动解压 5 个权重文件到上方目录。" +
            "也可以把文件手动复制到该目录，或用下方按钮逐个导入。",
        color = Muted, fontSize = 13.sp, lineHeight = 19.sp
    )
    Spacer(Modifier.height(12.dp))
    SecondaryButton("逐个导入单个文件", enabled = !importing, onClick = onImportSingle)

    if (modelFiles.isNotEmpty()) {
        Spacer(Modifier.height(20.dp))
        Text("已导入文件", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            modelFiles.forEach { file ->
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            SelectionContainer {
                                Text(file.name, color = Ink, fontSize = 14.sp, lineHeight = 20.sp)
                            }
                            Text(ModelStore.formatSize(file.length()), color = Muted, fontSize = 13.sp)
                        }
                        TextButton(onClick = { onDelete(file) }) {
                            Text("删除", color = Red, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}
