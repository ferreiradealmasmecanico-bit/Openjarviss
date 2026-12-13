package ai.openjarvis.mobile

import java.net.URI

object InputValidator {
    fun validateHttpUrl(rawUrl: String) {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrElse {
            throw IllegalArgumentException("Informe uma URL HTTP ou HTTPS válida.")
        }
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            throw IllegalArgumentException("Informe uma URL HTTP ou HTTPS válida.")
        }
    }

    fun validateMessage(message: String) {
        if (message.isBlank()) throw IllegalArgumentException("A mensagem não pode ficar vazia.")
        if (message.length > 12000) throw IllegalArgumentException("A mensagem excede 12000 caracteres.")
    }
}
