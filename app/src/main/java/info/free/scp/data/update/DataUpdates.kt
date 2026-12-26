package info.free.scp.data.update

import android.content.Context
import android.os.SystemClock
import android.util.Log
import info.free.scp.BuildConfig
import info.free.scp.Startup
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val WIFI_ONLY = "detail_wifi_only"

/** [ready]：等启动阶段把数据库文件换好，之前不能读写它们。 */
internal class DataUpdates(private val context: Context, private val ready: suspend () -> Unit = Startup::awaitAll) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operations = Mutex()
    private val prefs = context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
    private val databases = UpdateDatabases(context)
    private val importer = DetailPartImporter(databases)
    private val manifests = ManifestStore(context, prefs)
    private val installer = UpdateInstaller(context, databases, importer, ::network) { wifiOnly }
    private val mutableState = MutableStateFlow(DataUpdateState())
    val state = mutableState.asStateFlow()

    private var promptedExport: String? = null
    private val downloadLock = Any()
    private var downloadJob: Job? = null

    var wifiOnly: Boolean
        get() = prefs.getBoolean(WIFI_ONLY, true)
        set(value) { prefs.edit().putBoolean(WIFI_ONLY, value).apply() }

    @Synchronized
    fun claimMeteredPrompt(): Boolean {
        val current = state.value
        val export = current.catalogOffer ?: return false
        if (!current.confirmMetered || promptedExport == export) return false
        promptedExport = export
        return true
    }

    fun canConfirmCachedCatalog(): Boolean =
        state.value.catalogOffer != null && network().let { it.connected && it.metered } &&
            manifests.checkedRecently(System.currentTimeMillis())

    fun refresh() {
        scope.launch {
            ready()
            operations.withLock {
                manifests.load()
                runCatching { publishLocalState() }.onFailure { reportFailure(it) }
            }
        }
    }

    fun check(manual: Boolean = false) = runOperation("正在检查数据更新…") {
        manifests.load()
        val now = System.currentTimeMillis()
        val due = manual || manifests.isStale(now)
        val job = coroutineContext.job
        if (network().connected && due) {
            manifests.fetch(releaseSources(), now) {
                job.ensureActive()
                check(network().connected) { "请先连接网络" }
            }
        }
        publishLocalState()
        val connection = network()
        when {
            !connection.connected -> status(if (manual) "连接网络后可以检查更新" else "")
            state.value.catalogOffer != null && !connection.metered -> stageCatalog(checkNotNull(manifests.current), false, job)
            state.value.catalogOffer != null -> status("点击检查数据更新，确认使用计费网络下载目录库")
            manual && state.value.stagedCatalog != null -> status("目录更新将在下次冷启动时生效")
            manual -> status("目录已是最新")
            else -> status("")
        }
    }

    fun downloadCatalog() = runOperation("正在准备下载目录库…") {
        manifests.load()
        publishLocalState()
        if (state.value.catalogOffer != null) {
            stageCatalog(checkNotNull(manifests.current), true, coroutineContext.job)
        } else {
            status("没有待下载的目录更新")
        }
    }

    fun installPart(partId: String) = runOperation("正在准备下载正文块…") {
        manifests.load()
        val current = checkNotNull(manifests.current) { "请先检查数据更新" }
        val part = current.parts.firstOrNull { it.id == partId } ?: error("清单中已没有此正文块")
        databases.retryDetailOpen()
        publishLocalState()
        if (state.value.partActions[partId] == PartAction.SKIP) {
            status("正文块已安装")
            return@runOperation
        }
        require(!part.exceedsSizeLimit) { "正文块超过 200 MiB 下载或解压上限" }
        requirePartInstallReady()
        val job = coroutineContext.job
        val progress = beginTransfer(job, TransferKind.SINGLE_PART, listOf(part.file.size))
        progress.startPart(1, part.label)
        installer.installPart(current, part, releaseSources(), progress, job::ensureActive)
        publishLocalState()
        status("正文块已安装")
    }

    fun installAllParts() = runOperation("正在准备下载全部正文…") {
        manifests.load()
        val current = checkNotNull(manifests.current) { "请先检查数据更新" }
        databases.retryDetailOpen()
        publishLocalState()
        requirePartInstallReady()
        val pending = pendingPartDownloads(current.parts, state.value.partActions)
        if (pending.isEmpty()) return@runOperation status("")

        val job = coroutineContext.job
        val sources = releaseSources()
        val progress = beginTransfer(job, TransferKind.ALL_PARTS, pending.map { it.file.size })
        installer.requirePartNetwork(network())
        var installed = 0
        val failures = installDetailParts(pending) { index, part ->
            job.ensureActive()
            progress.startPart(index, part.label)
            installer.installPart(current, part, sources, progress, job::ensureActive)
            debugTransfer("Applied")
            publishLocalState()
            installed++
        }
        job.ensureActive()
        publishLocalState()
        val failure = failures.firstOrNull { it.cause is DetailRebuildFailure } ?: failures.firstOrNull()
        if (failure == null) {
            status("已安装全部可下载的正文块（$installed 块）")
        } else {
            val reason = failureMessage(failure.cause)
            val remaining = pending.size - installed - failures.size
            val stopped = if (remaining > 0) "还有 $remaining 块未下载。" else ""
            status("已安装 $installed 块，${failures.size} 块失败。${failure.part.label}：$reason$stopped")
            mutableState.update { it.copy(failed = true) }
        }
    }

    fun cancelDownload() {
        synchronized(downloadLock) {
            val job = downloadJob ?: return
            if (state.value.transfer == null) return
            mutableState.update { it.copy(cancellingDownload = true) }
            job.cancel()
        }
    }

    private fun beginTransfer(job: Job, kind: TransferKind, sizes: List<Long>): TransferTracker {
        synchronized(downloadLock) {
            downloadJob = job
            mutableState.update { it.copy(lastTransferKind = kind) }
        }
        return TransferTracker(kind, sizes, SystemClock::elapsedRealtime) { progress ->
            mutableState.update { it.copy(transfer = progress) }
        }
    }

    private fun requirePartInstallReady() {
        check(!state.value.detailInventoryUnavailable) { "无法读取本地正文库" }
        check(!state.value.obsoletePartsManifest) { "清单分块规则早于设备已安装的版本" }
        check(!databases.legacyDetailPending) { "请先重启应用以完成整库导入" }
    }

    private fun releaseSources() = ReleaseSources(
        onAttempt = { debugTransfer("Requesting from $it") },
        onSuccess = { debugTransfer("Verified from $it") }
    )

    private fun debugTransfer(event: String) {
        if (BuildConfig.DEBUG) {
            val transfer = state.value.transfer
            val asset = if (transfer == null) "manifest" else "${transfer.kind} ${transfer.partIndex}/${transfer.partCount} ${transfer.partLabel}"
            Log.d(UPDATE_LOG, "$event: $asset")
        }
    }

    private fun stageCatalog(current: UpdateManifest, allowMetered: Boolean, job: Job) {
        val progress = beginTransfer(job, TransferKind.CATALOG, listOf(current.catalog.size))
        progress.startPart(1, "")
        installer.stageCatalog(current, allowMetered, releaseSources(), progress, job::ensureActive)
        debugTransfer("Applied")
        publishLocalState()
        status("目录更新将在下次冷启动时生效")
    }

    private fun network() = UpdateNetwork.of(context)

    private fun publishLocalState() {
        val local = LocalUpdateState(manifests.current, databases, importer)
        mutableState.update { local.applyTo(it, network()) }
    }

    private fun runOperation(progress: String, action: CoroutineScope.() -> Unit) {
        scope.launch {
            ready()
            operations.withLock {
                try {
                    mutableState.update {
                        it.copy(busy = true, status = progress, failed = false, lastTransferKind = null)
                    }
                    action()
                } catch (cancelled: CancellationException) {
                    debugTransfer("Cancelled")
                    runCatching { publishLocalState() }
                    status(when (state.value.lastTransferKind) {
                        TransferKind.CATALOG -> "已取消目录下载"
                        TransferKind.ALL_PARTS -> "已停止批量下载，已安装的正文块已保留"
                        else -> "已取消正文下载"
                    })
                    throw cancelled
                } catch (failure: Exception) {
                    runCatching { publishLocalState() }
                    reportFailure(failure)
                } finally {
                    synchronized(downloadLock) {
                        downloadJob = null
                        mutableState.update { it.copy(busy = false, transfer = null, cancellingDownload = false) }
                    }
                }
            }
        }
    }

    private fun reportFailure(failure: Throwable) {
        status(failureMessage(failure))
        mutableState.update { it.copy(failed = true) }
    }

    private fun failureMessage(failure: Throwable): String {
        val cause = if (failure is DetailRebuildFailure) failure.cause ?: failure else failure
        val label = "Data update failed: ${cause.javaClass.simpleName}"
        // Network errors may include signed redirect URLs.
        if (cause is IOException || cause is ReleaseSourceFailure) Log.w(UPDATE_LOG, label)
        else Log.w(UPDATE_LOG, label, failure)
        return dataUpdateFailureMessage(failure)
    }

    private fun status(message: String) {
        mutableState.update { it.copy(status = message, failed = false) }
    }

}
