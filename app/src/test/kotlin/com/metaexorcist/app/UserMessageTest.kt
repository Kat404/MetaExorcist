package com.metaexorcist.app

import com.metaexorcist.core.FileFormat
import com.metaexorcist.core.SanitizationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The vocabulary the user is shown.
 *
 * The tests here are the part of the screen that does NOT need a phone: what the app says, and what
 * it refuses to say. The SAF plumbing is verified on a device (issue #21); the words are verified
 * here, on the JVM, and they are the ones a user reads when the tool refuses.
 */
class UserMessageTest {
    @Test
    fun `the four domain failures have four different messages`() {
        val messages =
            listOf(
                SanitizationException.UnsupportedFormat("x"),
                SanitizationException.FormatNotYetSupported(FileFormat.ISO_BMFF),
                SanitizationException.MalformedFile(IllegalStateException("y")),
                SanitizationException.ReadFailed(java.io.IOException("z")),
            ).map { UserMessage.of(it) }

        assertEquals(4, messages.distinct().size, "cada fallo del dominio tiene su propio mensaje")
        assertTrue(
            messages.all { it.isNotBlank() },
            "ningún mensaje puede estar vacío: un fallo sin texto es un fallo sin explicación",
        )
    }

    @Test
    fun `a format that is known but not supported yet says which one`() {
        val message = UserMessage.of(SanitizationException.FormatNotYetSupported(FileFormat.ISO_BMFF))

        assertTrue(
            message.contains(FileFormat.ISO_BMFF.name),
            "el mensaje tiene que decir QUÉ formato es, no un 'no soportado' plano: $message",
        )
    }

    @Test
    fun `the messages say that nothing was changed`() {
        val messages =
            listOf(
                SanitizationException.UnsupportedFormat("x"),
                SanitizationException.FormatNotYetSupported(FileFormat.ISO_BMFF),
                SanitizationException.MalformedFile(IllegalStateException("y")),
                SanitizationException.ReadFailed(java.io.IOException("z")),
            ).map { UserMessage.of(it) }

        assertTrue(
            messages.all { it.contains("no se ha cambiado nada") },
            "un fallo tiene que dejar claro que el fichero original sigue como estaba: $messages",
        )
    }

    @Test
    fun `an unexpected failure does not leak its own words`() {
        val failure = IllegalStateException("NullPointerException at com.metaexorcist.core.Sanitizer.kt:42")

        val message = UserMessage.of(failure)

        assertFalse(
            message.contains("Sanitizer.kt"),
            "una excepción que no es del dominio no puede enseñar su rastro al usuario: $message",
        )
        assertFalse(message.contains("NullPointer"), "…ni el nombre de la excepción: $message")
    }

    @Test
    fun `an unexpected failure is not a domain failure`() {
        assertFalse(UserMessage.isDomain(IllegalStateException("z")), "no es del dominio")
        assertTrue(
            UserMessage.isDomain(SanitizationException.MalformedFile(IllegalStateException("y"))),
            "un fichero mal formado sí es del dominio: es el fichero del usuario, no un fallo nuestro",
        )
    }

    @Test
    fun `a document the provider will not let us write says it was skipped without changes`() {
        val message = UserMessage.notWritable()

        assertTrue(message.contains("no permite escribir"), "dice el motivo: $message")
        assertTrue(message.contains("sin cambiar nada"), "deja claro que no se tocó: $message")
        assertFalse(message.contains("Exception"), "sin nombres de excepción: $message")
    }

    @Test
    fun `provider and permission failures are domain failures and are not logged as bugs`() {
        val logged = mutableListOf<Throwable>()
        val failures =
            listOf(
                SanitizationException.MalformedFile(IllegalStateException("bad")),
                java.io.IOException("io"),
                SecurityException("revoked URI"),
                IllegalArgumentException("bad URI"),
                UnsupportedOperationException("provider refused"),
            )

        for (failure in failures) {
            val result = UserMessage.failed(failure) { logged += it }

            assertTrue(result.domain, "${failure::class.simpleName} must be a domain failure")
            assertTrue(result.message.isNotBlank(), "the user needs a message for ${failure::class.simpleName}")
        }
        assertTrue(logged.isEmpty(), "provider/domain failures must not be logged as app bugs: $logged")
    }

    @Test
    fun `a genuine bug is still logged and shows the unexpected message`() {
        val logged = mutableListOf<Throwable>()

        val result = UserMessage.failed(IllegalStateException("bug in our code")) { logged += it }

        assertFalse(result.domain, "an IllegalStateException is not a domain failure")
        assertEquals(1, logged.size, "a genuine bug must be logged")
        assertTrue(result.message.contains("no esperábamos"), "message: ${result.message}")
    }

    @Test
    fun `a success says what was cleaned`() {
        assertTrue(
            UserMessage.of(FileFormat.JPEG).contains("foto"),
            "la foto se dice que es una foto: ${UserMessage.of(FileFormat.JPEG)}",
        )
        assertTrue(
            UserMessage.of(FileFormat.ISO_BMFF).contains("vídeo"),
            "el vídeo se dice que es un vídeo: ${UserMessage.of(FileFormat.ISO_BMFF)}",
        )
        assertTrue(
            UserMessage.of(FileFormat.HEIF).contains("foto") &&
                UserMessage.of(FileFormat.HEIF).contains("HEIC"),
            "el HEIC se dice que es una foto HEIC: ${UserMessage.of(FileFormat.HEIF)}",
        )
    }
}
