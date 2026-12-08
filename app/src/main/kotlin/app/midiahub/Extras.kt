package app.midiahub

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** Completar o nome enquanto digita: acha um título que começa com o que foi escrito (ignora maiúsculas e acentos). */
object Suggest {
    private fun fold(s: String): String = buildString(s.length) {
        for (c in s) append(java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)[0].lowercaseChar())
    }
    /** Título completo que continua o texto digitado, ou null. A ordem de [pool] é a prioridade (histórico primeiro). */
    fun complete(typed: String, pool: List<String>): String? {
        if (typed.trim().length < 2) return null
        val f = fold(typed)
        for (t in pool) { val title = t.trim(); if (title.length > typed.length && fold(title).startsWith(f)) return title }
        return null
    }
}

/** Mostra o resto do nome sugerido em cinza claro, logo depois do que foi digitado (efeito "fantasma"). */
private class GhostTransformation(private val ghost: String, private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val out = buildAnnotatedString { append(text); if (ghost.isNotEmpty()) withStyle(SpanStyle(color = color)) { append(ghost) } }
        return TransformedText(out, object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = minOf(offset, text.length)
        })
    }
}

/** Campo de pesquisa com completar automático: a continuação aparece esmaecida e o botão "Aceitar" a escreve no campo. */
@Composable fun AutoCompleteField(value: String, onValueChange: (String) -> Unit, pool: List<String>, modifier: Modifier = Modifier,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null, onSearch: () -> Unit = {}) {
    val sug = remember(value, pool) { Suggest.complete(value, pool) }
    val ghost = sug?.substring(value.length).orEmpty()
    val ghostColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val vt = remember(ghost, ghostColor) { GhostTransformation(ghost, ghostColor) }
    OutlinedTextField(value, onValueChange, modifier, label = label, placeholder = placeholder, leadingIcon = leadingIcon, singleLine = true,
        visualTransformation = vt,
        trailingIcon = if (sug == null && trailing == null) null else ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sug != null) TextButton({ onValueChange(sug) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("✓ Aceitar", maxLines = 1) }
                trailing?.invoke()
            } }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }))
}

/** Copia o nome do autor e avisa. Use o resultado como `copy(nome)`. */
@Composable fun rememberAuthorCopy(st: AppState): (String) -> Unit {
    val clip = LocalClipboardManager.current
    return remember(clip, st) { { n: String -> clip.setText(AnnotatedString(n)); st.toast = "Autor copiado: $n" } }
}

/** Autor como parte das informações (texto): tocar copia o nome para colar na pesquisa. */
@Composable fun AuthorLine(name: String, copy: (String) -> Unit, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelMedium) {
    Text("✍ $name", modifier.clickable { copy(name) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style, color = MaterialTheme.colorScheme.tertiary)
}

/** Marca d'água da logo no fundo (Biblioteca, Busca e Ajustes). */
@Composable fun Watermark(modifier: Modifier = Modifier) =
    Image(painterResource(R.drawable.aniteca_logo), null, modifier.fillMaxSize().padding(36.dp).alpha(0.07f), contentScale = ContentScale.Fit)

/** Cores dos itens de lista sem fundo, para a marca d'água aparecer por trás. */
@Composable fun liClear() = ListItemDefaults.colors(containerColor = Color.Transparent)
