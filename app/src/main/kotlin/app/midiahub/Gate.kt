package app.midiahub

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Recursos liberados só para uma conta. A mecânica de Imagens (aba, busca, biblioteca, nozomi.la e hentaileague.com)
 * existe apenas para a conta [IMAGES_EMAIL]; em qualquer outra conta o app continua sem Imagens.
 */
object Gate {
    const val IMAGES_EMAIL = "muhalgc@gmail.com"
    var images by mutableStateOf(false)
        private set
    /** Chamado ao abrir o app e quando a conta muda (entrar/sair). */
    fun setEmail(email: String?) { images = email?.trim()?.lowercase() == IMAGES_EMAIL }
}

/** Tipos que o app mostra agora: Anime e Mangá para todos; Imagem só na conta liberada. */
fun activeKinds(): List<Kind> = if (Gate.images) listOf(Kind.VIDEO, Kind.COMIC, Kind.IMAGE) else listOf(Kind.VIDEO, Kind.COMIC)
/** Título (plural) do tipo nas abas da biblioteca. */
fun kindTitle(k: Kind): String = when (k) { Kind.VIDEO -> "Animes"; Kind.COMIC -> "Mangás"; Kind.IMAGE -> "Imagens" }
