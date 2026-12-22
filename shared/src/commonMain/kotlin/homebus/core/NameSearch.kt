package homebus.core

/**
 * Поиск ивритских названий по русскому вводу без интернета.
 * «Бар Кохба» и «בר כוכבא» превращаются в одинаковый скелет из согласных: BR KKB.
 */
object NameSearch {
    private val ru = mapOf(
        'б' to "B", 'в' to "B", 'г' to "G", 'д' to "D", 'ж' to "S", 'з' to "S", 'к' to "K", 'л' to "L", 'м' to "M",
        'н' to "N", 'п' to "P", 'р' to "R", 'с' to "S", 'т' to "T", 'ф' to "P", 'х' to "K", 'ц' to "S", 'ч' to "S",
        'ш' to "S", 'щ' to "S",
    )
    private val he = mapOf(
        'ב' to "B", 'ג' to "G", 'ד' to "D", 'ז' to "S", 'ח' to "K", 'ט' to "T", 'כ' to "K", 'ך' to "K", 'ל' to "L",
        'מ' to "M", 'ם' to "M", 'נ' to "N", 'ן' to "N", 'ס' to "S", 'פ' to "P", 'ף' to "P", 'צ' to "S", 'ץ' to "S",
        'ק' to "K", 'ר' to "R", 'ש' to "S", 'ת' to "T",
    )
    private val latin = mapOf(
        'b' to "B", 'v' to "B", 'w' to "B", 'g' to "G", 'd' to "D", 'z' to "S", 'j' to "S", 'k' to "K", 'c' to "K", 'q' to "K",
        'l' to "L", 'm' to "M", 'n' to "N", 'p' to "P", 'f' to "P", 'r' to "R", 's' to "S", 't' to "T", 'x' to "K",
    )

    fun skeleton(text: String): List<String> = text.lowercase()
        .split(' ', '/', '-', '־', ',', '(', ')', '.', '–').mapNotNull { word ->
            val out = StringBuilder()
            for (c in word) {
                if (c.isDigit()) { out.append(c); continue }
                // Вав в начале слова — согласная (ויצמן — Вейцман), в середине — гласная
                val code = (if (c == 'ו' && out.isEmpty()) "B" else null) ?: ru[c] ?: he[c] ?: latin[c] ?: continue
                // «цх», «тц», двойные буквы — один звук
                if (code == "S" && out.isNotEmpty() && out.last() == 'T') out.deleteAt(out.length - 1)
                if (out.isEmpty() || out.last().toString() != code) out.append(code)
            }
            out.toString().ifEmpty { null }
        }

    class Entry(val name: String) {
        internal val words = skeleton(name)
        internal val plain = name.lowercase()
        internal val startsWithHe = name.startsWith('ה') || "/ה" in name || " ה" in name
    }

    /** Русское «Г» часто пишется через ה (Герцль), а «в» в середине — через ו (Давид): пробуем и без них. */
    private fun variants(word: String): List<String> {
        val base = listOf(word, if (word.startsWith("G")) word.drop(1) else word)
        return (base + base.map { it.take(1) + it.drop(1).replace("B", "") })
            .map { w -> w.fold("") { a, c -> if (a.isNotEmpty() && a.last() == c && !c.isDigit()) a else a + c } }
            .filter { it.isNotEmpty() }.distinct()
    }

    /** Насколько название подходит: 0 — не подходит, больше — лучше. */
    fun match(query: String, entry: Entry): Int {
        val q = query.trim().lowercase()
        if (q.length < 2) return 0
        val at = entry.plain.indexOf(q)
        if (at == 0) return 100
        if (at > 0) return 80
        val words = skeleton(q)
        if (words.isEmpty() || words.sumOf { it.length } < 2) return 0
        var from = 0
        var score = 60
        for ((i, w) in words.withIndex()) {
            val last = i == words.size - 1
            val forms = variants(w)
            val hit = (from until entry.words.size).firstOrNull { k ->
                forms.any { entry.words[k] == it || (last && it.length >= 3 && entry.words[k].startsWith(it)) }
            } ?: return 0
            if (entry.words[hit] != w) score -= if (entry.words[hit] in forms) 4 else 10
            // Слова одного названия стоят рядом: разрыв между ними — почти наверняка другая улица
            score -= (hit - from) * if (i == 0) 3 else 18
            from = hit + 1
        }
        if (q[0] == 'г' && words[0].length > 1 && entry.startsWithHe) score += 8
        // Одно короткое слово совпадает слишком со многим
        if (words.size == 1 && words[0].length < 3) score -= 25
        return score.coerceAtLeast(1)
    }
}
