package app.midiahub
import java.text.Normalizer

/** Compara o que você digitou com o título e com o autor (sem acento e sem diferença de maiúscula). */
object Rel {
    private val marks = Regex("\\p{M}+")
    private val nonAlnum = Regex("[^a-z0-9]+")
    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "")
    fun score(q: String, title: String): Int {
        val t = norm(title)
        return norm(q).split(nonAlnum).filter { it.length >= 2 }.count { it in t }
    }
    /** Nota de um resultado: nome e (se ligado) o autor. Qualquer um dos dois que combine conta. */
    fun hit(q: String, h: Hit, withAuthor: Boolean): Int =
        maxOf(score(q, h.title), if (withAuthor && !h.author.isNullOrBlank()) score(q, h.author) else 0)
}
