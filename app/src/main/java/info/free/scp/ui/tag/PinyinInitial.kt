package info.free.scp.ui.tag

import android.icu.text.AlphabeticIndex
import java.util.Locale

/** 汉字的拼音首字母，用系统 ICU 的中文索引。 */
internal fun pinyinInitialResolver(): (String) -> String {
    val index = AlphabeticIndex<Any>(Locale.SIMPLIFIED_CHINESE)
        .addLabels(Locale.ENGLISH)
        .buildImmutableIndex()
    return { name ->
        val label = index.getBucket(index.getBucketIndex(name)).label
        if (label.length == 1 && label[0] in 'A'..'Z') label else OTHER_INITIAL
    }
}
