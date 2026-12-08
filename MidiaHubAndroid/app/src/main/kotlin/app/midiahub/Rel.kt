package app.midiahub
import java.text.Normalizer

/** Compara o que você digitou com o título (sem acento e sem diferença de maiúscula). */
object Rel {
    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    fun score(q: String, title: String): Int {
        val t = norm(title)
        return norm(q).split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }.count { it in t }
    }
}
