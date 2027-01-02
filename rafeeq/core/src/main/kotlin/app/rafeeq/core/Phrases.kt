package app.rafeeq.core

/**
 * كلام الرفيق. لكل موقف أكثر من صيغة تتبدّل مع الأيام حتى لا يصير التنبيه ضجيجًا معتادًا.
 * {name} يُحذف مع فاصله إذا لم يُدخل المستخدم اسمه.
 */
object Phrases {
    data class Line(val title: String, val body: String)

    fun of(event: DayEvent, name: String): Line {
        val options = lines(event)
        val (title, body) = options[Math.floorMod(event.day.toEpochDay(), options.size.toLong()).toInt()]
        return Line(fill(title, name), fill(body, name))
    }

    fun greeting(hour: Int, name: String): String = fill(
        when (hour) {
            in 4..11 -> "صباح الخير يا {name}"
            in 12..16 -> "يا هلا {name}"
            else -> "مساء الخير يا {name}"
        },
        name,
    )

    fun leftHome(name: String) = Line(fill("الله معك يا {name}", name), "بسم الله، توكلت على الله — قلت دعاء الخروج؟")
    fun cameHome(name: String) = Line(fill("نوّرت بيتك يا {name}", name), "سمِّ بالله وسلّم على أهلك.")

    internal fun fill(text: String, name: String): String {
        val n = name.trim()
        if (n.isNotEmpty()) return text.replace("{name}", n)
        return text.replace(" يا {name}", "").replace(" {name}", "").replace("{name}، ", "")
    }

    private fun lines(e: DayEvent): List<Pair<String, String>> = when (e.kind) {
        EventKind.ADHAN -> if (e.isJumuah) listOf(
            "حان أذان الجمعة" to "أنصت للخطبة يا {name}، ولا تنس الدعاء في آخر ساعة اليوم.",
        ) else when (e.prayer!!) {
            Prayer.FAJR -> listOf(
                "أذان الفجر — الصلاة خير من النوم" to "قم يا {name}، ركعتا الفجر خير من الدنيا وما فيها.",
                "يلا {name}، الفجر أذّن" to "من صلّى الصبح فهو في ذمة الله.",
            )
            Prayer.DHUHR -> listOf(
                "يلا {name}، أذّن الظهر" to "ردّد مع المؤذن، وبعدها لك دعوة ما تُرد.",
                "حان الآن أذان الظهر" to "خذ لك راحة من شغلك يا {name}، الصلاة أولًا.",
            )
            Prayer.ASR -> listOf(
                "يلا {name}، أذّن العصر" to "حافظ عليها، هي الصلاة الوسطى.",
                "حان الآن أذان العصر" to "من صلّى البردين دخل الجنة: الفجر والعصر.",
            )
            Prayer.MAGHRIB -> if (e.deck == "iftar") listOf(
                "أذّن المغرب — تقبّل الله صيامك يا {name}" to "ذهب الظمأ وابتلّت العروق وثبت الأجر إن شاء الله.",
            ) else listOf(
                "يلا {name}، أذّن المغرب" to "وقتها قصير، بادر لها.",
                "حان الآن أذان المغرب" to "ردّد مع المؤذن يا {name}، ثم صلِّ على النبي ﷺ.",
            )
            Prayer.ISHA -> listOf(
                "يلا {name}، أذّن العشاء" to "من صلّى العشاء في جماعة فكأنما قام نصف الليل.",
                "حان الآن أذان العشاء" to "اختم يومك بها يا {name}.",
            )
        }
        EventKind.BETWEEN -> listOf(
            "ادعُ الآن يا {name}" to "الدعاء لا يُردّ بين الأذان والإقامة.",
            "دعوة ما تُرد" to "أنت الآن بين الأذان والإقامة، اسأل الله حاجتك.",
        )
        EventKind.AFTER_PRAYER -> listOf(
            "تقبّل الله يا {name}" to "لا تقوم قبل أذكار ما بعد صلاة ${e.prayerLabel}.",
            "أذكار بعد صلاة ${e.prayerLabel}" to "دقيقتان بس، وأجرها عظيم.",
        )
        EventKind.PRAYER_CHECK -> listOf(
            "{name}، صلّيت ${e.prayerLabel}؟" to "باقي شوي ويخرج وقتها. إذا صلّيت علّمها وأنا أرتاح عليك.",
        )
        EventKind.MORNING -> listOf(
            "لا تنسى أذكار الصباح يا {name}" to "حصّن يومك قبل ما تبدأ.",
            "لا تنسى أذكار الصباح يا {name}" to "دقائق بسيطة تبدأ بها يومك مع الله.",
        )
        EventKind.EVENING -> listOf(
            "لا تنسى أذكار المساء يا {name}" to "حصّن ليلك قبل الغروب.",
            "لا تنسى أذكار المساء يا {name}" to "وقتها الآن، والأفضل قبل الغروب.",
        )
        EventKind.BEFORE_MAGHRIB -> listOf(
            "دقائق وتغرب الشمس" to "سبّح واستغفر وادعُ يا {name}، ﴿وَسَبِّحْ بِحَمْدِ رَبِّكَ قَبْلَ طُلُوعِ الشَّمْسِ وَقَبْلَ الْغُرُوبِ﴾.",
        )
        EventKind.DUHA -> listOf(
            "يلا {name}، الآن ركعتا الضحى" to "ركعتان تجزئان عن صدقة كل مفاصلك.",
            "الضحى يا {name}" to "صلاة الأوّابين، ركعتان ما تاخذ منك خمس دقائق.",
            "لا تفوّت الضحى" to "وصّى بها النبي ﷺ أبا هريرة.",
        )
        EventKind.KAHF -> listOf(
            "جمعة مباركة يا {name}" to "لا تنس سورة الكهف، وأكثر من الصلاة على النبي ﷺ.",
        )
        EventKind.JUMUAH_PREP -> listOf(
            "بكّر للجمعة يا {name}" to "اغتسل وتطيّب والبس أحسن ثيابك، والمشي إليها أجر.",
        )
        EventKind.FRIDAY_LAST_HOUR -> listOf(
            "آخر ساعة من الجمعة يا {name}" to "ساعة ترجى فيها الإجابة إلى أذان المغرب. ارفع يديك.",
        )
        EventKind.WITR -> listOf(
            "أوترت يا {name}؟" to "ولو بركعة واحدة تختم بها ليلك.",
            "لا تنم قبل الوتر" to "اجعلوا آخر صلاتكم بالليل وترًا.",
        )
        EventKind.SLEEP -> listOf(
            "تصبح على خير يا {name}" to "أذكار النوم قبل ما تغمض عينك.",
            "وقت الراحة" to "توضأ، واقرأ آية الكرسي والمعوذات، ونم مطمئنًا.",
        )
        EventKind.QIYAM -> listOf(
            "الثلث الأخير من الليل" to "ركعتان ودعوة يا {name}، «من يدعوني فأستجيب له».",
        )
        EventKind.QURAN -> listOf(
            "وردك من القرآن يا {name}" to "ولو صفحة واحدة. القليل الدائم أحب إلى الله.",
            "مصحفك ينتظرك" to "خذ لك وقتًا هادئًا معه.",
        )
        EventKind.FAST_TOMORROW -> listOf(
            "بكرة ${e.note}" to "تنوي الصيام يا {name}؟ جهّز سحورك.",
        )
        EventKind.ARAFAH_DUA -> listOf(
            "خير الدعاء دعاء يوم عرفة" to "أكثر من لا إله إلا الله وحده لا شريك له يا {name}.",
        )
        EventKind.SUHOOR -> listOf(
            "وقت السحور يا {name}" to "تسحّروا فإن في السحور بركة.",
        )
        EventKind.FASTING_DUA -> listOf(
            "دعوة الصائم لا تُرد" to "دقائق ويؤذّن المغرب، ادعُ يا {name} قبل فطورك.",
        )
        EventKind.LAYLAT_AL_QADR -> listOf(
            "${e.note}" to "اللهم إنك عفو تحب العفو فاعف عني. لا تفوّتها يا {name}.",
        )
        EventKind.LIGHT_DHIKR -> listOf(
            "استغفر الله يا {name}" to "استغفار خفيف وأنت مكانك.",
            "صلِّ على النبي ﷺ" to "من صلّى عليه صلاة صلّى الله عليه بها عشرًا.",
            "كلمتان خفيفتان" to "سبحان الله وبحمده، سبحان الله العظيم.",
        )
        EventKind.LEAVE_HOME -> listOf(
            "طالع من البيت يا {name}؟" to "بسم الله، توكلت على الله، لا حول ولا قوة إلا بالله.",
        )
    }
}
