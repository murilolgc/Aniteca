package app.midiahub

/** Reconhecimento simples por palavras no link/título. Pode errar: dá para marcar/desmarcar à mão. */
object Nsfw {
    private val parts = listOf("porn", "hentai", "nsfw", "xxx", "erotic", "xvideos", "xnxx", "redtube", "youporn",
        "spankbang", "nhentai", "hanime", "rule34", "e-hentai", "exhentai", "fakku", "tsumino", "onlyfans",
        "brazzers", "bangbros", "hqporner", "javhd")
    private val words = setOf("sex", "sexy", "nude", "nudes", "naked", "fetish", "milf", "lewd", "adult", "adults",
        "r18", "r34", "porno", "jav", "erome", "18plus", "hardcore", "bdsm")
    fun detect(vararg texts: String): Boolean {
        val t = texts.joinToString(" ").lowercase()
        return parts.any { it in t } || t.split(Regex("[^a-z0-9]+")).any { it in words }
    }
}
