package app.midiahub

/**
 * Registro de erros e anomalias (busca sem resultado, página sem capítulos, falha de rede...). Vai para a nuvem do próprio usuário
 * (tabela app_errors, só ele lê) para a causa poder ser lida e interpretada. Não leva senha, cookie nem conteúdo de página:
 * só o tipo do problema, o endereço do site/página, o termo pesquisado e a mensagem do erro.
 */
object ErrorLog {
    class Entry(val kind: String, val source: String?, val page: String?, val query: String?, val detail: String?)
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<Entry>()
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun report(kind: String, source: String? = null, page: String? = null, query: String? = null, detail: String? = null, always: Boolean = false) {
        try {
            val key = kind + "|" + (page ?: source) + "|" + query
            val now = System.currentTimeMillis()
            if (!always && now - (seen[key] ?: 0L) < 30 * 60_000L) return   // o mesmo problema só conta uma vez a cada 30 minutos
            if (seen.size > 500) seen.clear()
            seen[key] = now
            if (queue.size < 100) queue.add(Entry(kind, source?.take(300), page?.take(400), query?.take(120), detail?.take(600)))
        } catch (e: Exception) { }
    }
    fun pending() = queue.isNotEmpty()
    fun drain(max: Int = 40): List<Entry> { val out = ArrayList<Entry>(); while (out.size < max) { out.add(queue.poll() ?: break) }; return out }
    fun requeue(items: List<Entry>) { items.forEach { if (queue.size < 100) queue.add(it) } }
}
