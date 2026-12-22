package info.free.scp.data.catalog

/** 从“173”“cn 1000”“SCP-173-J”“049-ex”这类输入识别出的编号。 */
data class DocNumber(val digits: String, val cn: Boolean, val joke: Boolean = false, val explained: Boolean = false) {
    val link: String = buildString {
        append("/scp-")
        if (cn) append("cn-")
        append(digits)
        if (joke) append("-j")
        if (explained) append("-ex")
    }

    companion object {
        private val pattern = Regex(
            "^(?:scp)?[\\s\\-_]*(cn)?[\\s\\-_]*(\\d{1,5})[\\s\\-_]*(cn)?[\\s\\-_]*(j|ex)?$", RegexOption.IGNORE_CASE)
        private val separators = Regex("[,，、;；\\n]+")

        fun parse(input: String): DocNumber? {
            val match = pattern.matchEntire(input.trim()) ?: return null
            val (cnBefore, number, cnAfter, suffix) = match.destructured
            return DocNumber(
                digits = number.trimStart('0').padStart(3, '0'),
                cn = cnBefore.isNotEmpty() || cnAfter.isNotEmpty(),
                joke = suffix.equals("j", ignoreCase = true),
                explained = suffix.equals("ex", ignoreCase = true)
            )
        }

        /** 没写 cn 时，同时给出主站和中分两篇。 */
        fun candidates(input: String): List<DocNumber> {
            val number = parse(input) ?: return emptyList()
            return if (number.cn) listOf(number) else listOf(number, number.copy(cn = true))
        }

        /** 批量导入：逗号、顿号、分号或换行分隔；同一段里也可以用空格分隔多个编号。 */
        fun parseList(input: String): List<DocNumber> = input.split(separators).flatMap { segment ->
            val whole = parse(segment)
            if (whole != null) listOf(whole) else segment.split(Regex("\\s+")).mapNotNull(::parse)
        }.distinct()
    }
}
