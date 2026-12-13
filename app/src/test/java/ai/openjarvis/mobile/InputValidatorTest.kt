package ai.openjarvis.mobile

import org.junit.Assert.assertThrows
import org.junit.Test

class InputValidatorTest {
    @Test
    fun acceptsHttpsAndHttpUrls() {
        InputValidator.validateHttpUrl("https://example.com/v1")
        InputValidator.validateHttpUrl("http://192.168.1.10:8000")
    }

    @Test
    fun rejectsInvalidUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            InputValidator.validateHttpUrl("javascript://example")
        }
        assertThrows(IllegalArgumentException::class.java) {
            InputValidator.validateHttpUrl("example.com")
        }
    }

    @Test
    fun rejectsBlankAndOversizedMessages() {
        assertThrows(IllegalArgumentException::class.java) {
            InputValidator.validateMessage(" ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            InputValidator.validateMessage("x".repeat(12001))
        }
    }
}
