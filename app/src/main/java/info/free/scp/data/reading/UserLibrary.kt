package info.free.scp.data.reading

import android.util.Log
import info.free.scp.SCPConstants.HISTORY_TYPE
import info.free.scp.SCPConstants.LATER_TYPE
import info.free.scp.Startup
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpLikeModel
import info.free.scp.bean.ScpRecordModel
import info.free.scp.db.AppInfoDatabase
import info.free.scp.util.PreferenceUtil
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 用户数据的界面入口：读取全是 Flow，任何一处改动，所有列表和阅读页都会同步更新。 */
object UserLibrary {
    private val rules = ReadingListRepository()

    private fun <T> observe(source: AppInfoDatabase.() -> Flow<T>): Flow<T> = flow {
        Startup.await()
        emitAll(AppInfoDatabase.getInstance().source())
    }.flowOn(Dispatchers.IO)

    private fun links(source: AppInfoDatabase.() -> Flow<List<String>>): StateFlow<Set<String>> =
        observe(source).map { it.toHashSet() as Set<String> }
            .stateIn(Startup.scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val readLinks = links { likeAndReadDao().observeReadLinks() }
    val likedLinks = links { likeAndReadDao().observeLikedLinks() }
    val laterLinks = links { readRecordDao().observeLaterLinks() }

    fun document(link: String): Flow<ScpLikeModel?> = observe { likeAndReadDao().observe(normalizeLink(link)) }
    fun history(): Flow<List<ScpRecordModel>> = observe { readRecordDao().observe(HISTORY_TYPE) }
    fun recent(limit: Int): Flow<List<ScpRecordModel>> = observe { readRecordDao().observeRecent(limit) }
    fun later(): Flow<List<ScpRecordModel>> = observe { readRecordDao().observe(LATER_TYPE) }
    fun boxes(): Flow<List<ScpLikeBox>> = observe { likeAndReadDao().observeBoxes() }
    fun boxCounts(): Flow<Map<Int, Int>> = observe { likeAndReadDao().observeBoxCounts() }
        .map { rows -> rows.associate { it.boxId to it.count } }
    fun liked(boxId: Int): Flow<List<ScpLikeModel>> = observe { likeAndReadDao().observeBox(boxId) }

    /** 写入不跟随界面生命周期：离开页面也会完成，且按调用顺序执行。 */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun write(action: ReadingListRepository.() -> Unit) {
        Startup.scope.launch(writer) {
            Startup.await()
            try {
                rules.action()
            } catch (failure: Exception) {
                Log.w("ScpLibrary", "Write failed", failure)
                Startup.report("刚才的改动没有保存下来：${failure.message ?: "写入失败"}")
            }
        }
    }

    // 积分规则沿用原版：读完 +5，收藏 +2，打开、加入待读 +1。状态没有变化时不计分
    fun setRead(link: String, title: String, read: Boolean) = write {
        if (setRead(link, title, read)) PreferenceUtil.addPoints(if (read) 5 else -5)
    }
    fun like(link: String, title: String, boxId: Int = ReadingListRepository.DEFAULT_BOX_ID) = write {
        ensureDefaultBox()
        if (setLiked(link, title, boxId)) PreferenceUtil.addPoints(2)
    }
    fun unlike(link: String, title: String) = write { setUnliked(link, title) }
    fun setLater(link: String, title: String, later: Boolean) = write {
        if (!later) removeFromLater(link)
        else if (addToLater(link, title)) PreferenceUtil.addPoints(1)
    }
    fun addAllToLater(documents: List<Pair<String, String>>) = write {
        documents.forEach { (link, title) -> addToLater(link, title) }
    }
    /** 正文真正显示出来时调用，每次打开只调用一次。 */
    fun recordOpened(link: String, title: String) = write {
        recordOpened(link, title)
        PreferenceUtil.addPoints(1)
    }
    fun removeFromHistory(link: String) = write { removeFromHistory(link) }
    fun clearHistory() = write { clearHistory() }
    fun ensureDefaultBox() = write { ensureDefaultBox() }
    fun createBox(name: String) = write {
        ensureDefaultBox()
        createLikeBox(name)
    }
    fun renameBox(boxId: Int, name: String) = write { renameLikeBox(boxId, name) }
    fun deleteBox(boxId: Int, keepDocuments: Boolean) = write {
        if (keepDocuments) deleteLikeBoxAndMoveToDefault(boxId) else deleteLikeBoxAndClear(boxId)
    }
}
