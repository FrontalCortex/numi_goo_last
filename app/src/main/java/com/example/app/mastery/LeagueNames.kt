package com.example.app.mastery

/**
 * Lig botlarının adları. Türkçe ve uluslararası listeler sıralama tablosu tohum betiğindekiyle aynı
 * (`functions/scripts/seed-lesson-leaderboard-realistic.js`); Endonezce ve Arapça listeler eklendi.
 * Hepsi çocuk adı; soyadın en çok baş harfi yazılıyor. Saf mantık (birim testi MasteryLeagueTest).
 */
object LeagueNames {

    private val GIRL_TR = listOf("Elif", "Zeynep", "Defne", "Ecrin", "Azra", "Nehir", "Asya", "Eylül", "Duru", "Masal", "Ela", "İpek", "Su", "Lina", "Nisa", "Ada", "Miray", "Beren", "Öykü", "Yağmur")
    private val BOY_TR = listOf("Yusuf", "Eymen", "Ömer", "Mustafa", "Kerem", "Alparslan", "Göktuğ", "Emir", "Aras", "Çınar", "Burak", "Efe", "Arda", "Mert", "Kuzey", "Batuhan", "Ege", "Doruk", "Berat", "Selim")
    private val SURNAME_TR = listOf("Yılmaz", "Kaya", "Demir", "Şahin", "Çelik", "Yıldız", "Öztürk", "Aydın", "Arslan", "Doğan", "Kılıç", "Koç", "Kurt", "Polat")
    private val GIRL_INT = listOf("Emma", "Olivia", "Sofia", "Mia", "Chloe", "Lucia", "Hannah", "Amira", "Aisha", "Nadia", "Lea", "Isabella", "Maya", "Sara", "Anna", "Yuki", "Putri", "Ayu")
    private val BOY_INT = listOf("Liam", "Noah", "Lucas", "Leon", "Mateo", "Adam", "Elias", "Omar", "Daniel", "Hugo", "Luca", "Rayan", "Ethan", "Kenji", "Rizky", "Bima", "Jonas", "Ali")
    private val SURNAME_INT = listOf("Smith", "Müller", "García", "Rossi", "Martin", "Novak", "Schmidt", "Silva", "Haddad", "Kowalski", "Jensen", "Dubois", "Tanaka", "Santoso", "Wijaya", "Fischer", "López", "Petrov")
    private val GIRL_ID = listOf("Putri", "Ayu", "Siti", "Nadia", "Aisyah", "Zahra", "Salsabila", "Nabila", "Keisha", "Alya", "Dinda", "Citra", "Intan", "Rania", "Kirana", "Naura", "Syifa", "Tiara")
    private val BOY_ID = listOf("Rizky", "Bima", "Dimas", "Fajar", "Arif", "Raka", "Bagas", "Galih", "Fadil", "Rafi", "Daffa", "Naufal", "Yusuf", "Hafiz", "Satria", "Kenzo", "Arka", "Farel")
    private val SURNAME_ID = listOf("Santoso", "Wijaya", "Pratama", "Saputra", "Hidayat", "Nugroho", "Kusuma", "Setiawan", "Putra", "Lestari", "Utami", "Siregar")
    private val GIRL_AR = listOf("مريم", "فاطمة", "ليان", "جنى", "سارة", "نور", "رهف", "حلا", "لين", "ريم", "جود", "تالا", "ملك", "يارا", "سلمى", "دانة")
    private val BOY_AR = listOf("محمد", "أحمد", "يوسف", "عمر", "علي", "خالد", "حمزة", "آدم", "زياد", "كريم", "سليم", "ياسين", "مالك", "إياد", "فارس", "تميم")

    private class Pool(val girls: List<String>, val boys: List<String>, val surnames: List<String>?, val lowerLocale: String)

    private val TR = Pool(GIRL_TR, BOY_TR, SURNAME_TR, "tr")
    private val INT = Pool(GIRL_INT, BOY_INT, SURNAME_INT, "en")
    private val ID = Pool(GIRL_ID, BOY_ID, SURNAME_ID, "in")
    private val AR = Pool(GIRL_AR, BOY_AR, null, "ar")

    /**
     * Grubun bot adları, [bots] sırasıyla; grup içinde tekrar etmez. [language] uygulama dili
     * (`tr`, `en`, `in`/`id`, `ar`). Türkçede adların ~üçte biri uluslararası (tohum betiğindeki gibi
     * karışık); diğer dillerde o dilin listesi ağırlıklı.
     */
    fun namesFor(bots: List<LeagueBot>, language: String): List<String> {
        val used = HashSet<String>()
        return bots.map { bot ->
            val pool = poolFor(language, bot.nameIndex)
            val firsts = if (bot.girl) pool.girls else pool.boys
            var i = bot.nameIndex
            var name: String
            var tries = 0
            do {
                name = style(firsts[Math.floorMod(i, firsts.size)], pool, bot.nameStyle, i)
                i++
                tries++
            } while (!used.add(name) && tries < firsts.size * 3)
            name
        }
    }

    private fun poolFor(language: String, index: Int): Pool {
        val mixed = Math.floorMod(index / 7, 10) < 3
        return when (language.lowercase()) {
            "tr" -> if (mixed) INT else TR
            "in", "id" -> if (mixed) INT else ID
            "ar" -> AR
            else -> INT
        }
    }

    /** Çoğu yalnız ad, bir kısmı "Ad S." ya da küçük harfle (çocuklar adını öyle yazıyor). */
    private fun style(first: String, pool: Pool, styleRoll: Int, index: Int): String {
        val surnames = pool.surnames
        return when {
            surnames != null && styleRoll in 55..79 -> "$first ${surnames[Math.floorMod(index * 7 + styleRoll, surnames.size)].first()}."
            surnames != null && styleRoll >= 85 -> first.lowercase(java.util.Locale(pool.lowerLocale))
            else -> first
        }
    }
}
