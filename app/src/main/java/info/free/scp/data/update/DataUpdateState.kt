package info.free.scp.data.update

import java.io.IOException

internal data class DataUpdateState(
    val catalog: CatalogVersion? = null,
    val stagedCatalog: CatalogVersion? = null,
    val catalogOffer: String? = null,
    val confirmMetered: Boolean = false,
    val parts: List<DetailPart> = emptyList(),
    val partActions: Map<String, PartAction> = emptyMap(),
    val fullDetail: Boolean = false,
    val detailNeedsRebuild: Boolean = false,
    val detailInventoryUnavailable: Boolean = false,
    val legacyDetailPending: Boolean = false,
    val reinstallParts: Boolean = false,
    val obsoletePartsManifest: Boolean = false,
    val transfer: TransferProgress? = null,
    val cancellingDownload: Boolean = false,
    val lastTransferKind: TransferKind? = null,
    val busy: Boolean = false,
    val status: String = "",
    /** 最近一次操作失败（[status] 是失败原因），本地数据页据此显示错误色和“重试”。 */
    val failed: Boolean = false
)

/** 本机装了什么、清单里又有什么：读一次文件和数据库得出，再填进 [DataUpdateState]。 */
internal class LocalUpdateState(private val available: UpdateManifest?, private val databases: UpdateDatabases, importer: DetailPartImporter) {
    private val catalog = runCatching { databases.installedCatalog() }.getOrNull()
    private val staged = runCatching { databases.pendingCatalog() }.getOrNull()
    private val offer = available != null &&
        newerCatalog(available.catalogVersion, catalog) &&
        newerCatalog(available.catalogVersion, staged)
    private val inventory = runCatching { importer.inventory() }.getOrNull()
    private val installedParts = inventory?.parts.orEmpty()
    private val plan = if (available == null || inventory == null) emptyMap()
    else planParts(available.partsVersion, available.parts, installedParts)

    /** 传输进度和提示文字照旧。 */
    fun applyTo(state: DataUpdateState, network: UpdateNetwork): DataUpdateState = state.copy(
        catalog = catalog,
        stagedCatalog = staged,
        catalogOffer = available?.catalogVersion?.exportId?.takeIf { offer },
        confirmMetered = offer && network.connected && network.metered,
        parts = available?.parts.orEmpty(),
        partActions = plan,
        fullDetail = inventory?.fullImport == true,
        detailNeedsRebuild = databases.detailNeedsRebuild,
        detailInventoryUnavailable = inventory == null,
        legacyDetailPending = databases.legacyDetailPending,
        reinstallParts = available != null && installedParts.values.any {
            it.version.toInt() < available.partsVersion.toInt()
        },
        obsoletePartsManifest = available != null && installedParts.values.any {
            it.version.toInt() > available.partsVersion.toInt()
        }
    )
}

internal fun dataUpdateFailureMessage(failure: Throwable): String = when (failure) {
    is DetailRebuildFailure -> failure.cause?.let { "正文库重建失败。${dataUpdateFailureMessage(it)}" }
        ?: "正文库重建失败，请重试。"
    is IOException -> "数据下载或文件读写失败。"
    is IllegalArgumentException, is IllegalStateException -> failure.message
        ?.takeIf { message -> message.any { it in '\u4e00'..'\u9fff' } }
        ?: "数据更新失败，请重试。"
    else -> "数据更新失败，请重试。"
}
