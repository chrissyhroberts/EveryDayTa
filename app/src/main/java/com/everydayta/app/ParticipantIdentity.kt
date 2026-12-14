package com.everydayta.app

/**
 * Versioned participant-code validation. The checksum catches transcription
 * errors; it is not proof of issuance, identity or authorisation.
 */
object ParticipantCodeValidator {
    const val SCHEME = "mod97-10-v1"
    private const val STUDY_LENGTH = 4
    private const val SERIAL_LENGTH = 7
    private const val CHECK_LENGTH = 2
    const val CANONICAL_LENGTH = STUDY_LENGTH + SERIAL_LENGTH + CHECK_LENGTH

    data class ValidCode(
        val canonical: String,
        val formatted: String,
        val studyPrefix: String,
        val serial: String,
        val checkDigits: String
    )

    fun canonicalize(input: String): String {
        require(input.isNotEmpty()) { "Participant code is required" }
        val stripped = buildString(input.length) {
            input.forEach { char ->
                when {
                    char == '-' || char in ASCII_WHITESPACE -> Unit
                    else -> append(char)
                }
            }
        }
        require(stripped.length == CANONICAL_LENGTH) { "Participant code must contain 13 digits" }
        require(stripped.all { it in '0'..'9' }) { "Participant code must contain ASCII digits only" }
        return stripped
    }

    fun validate(input: String, expectedStudyPrefix: String? = null): ValidCode {
        val canonical = canonicalize(input)
        val study = canonical.take(STUDY_LENGTH)
        require(expectedStudyPrefix == null || expectedStudyPrefix == study) {
            "Participant code does not match the selected study"
        }
        val serial = canonical.substring(STUDY_LENGTH, STUDY_LENGTH + SERIAL_LENGTH)
        val check = canonical.takeLast(CHECK_LENGTH)
        val numericCheck = check.toInt()
        require(numericCheck in 2..98) { "Participant code has invalid check digits" }
        require(checkDigits(canonical.dropLast(CHECK_LENGTH)) == check) {
            "Participant code checksum is invalid"
        }
        require(remainder(canonical) == 1) { "Participant code checksum is invalid" }
        return ValidCode(canonical, format(canonical), study, serial, check)
    }

    fun generate(studyPrefix: String, serial: String): ValidCode {
        require(studyPrefix.length == STUDY_LENGTH && studyPrefix.all { it.isAsciiDigit() }) {
            "Study prefix must contain 4 ASCII digits"
        }
        require(serial.length == SERIAL_LENGTH && serial.all { it.isAsciiDigit() }) {
            "Participant serial must contain 7 ASCII digits"
        }
        val base = studyPrefix + serial
        val canonical = base + checkDigits(base)
        return validate(canonical, studyPrefix)
    }

    fun format(canonical: String): String {
        require(canonical.length == CANONICAL_LENGTH)
        return "${canonical.take(4)}-${canonical.substring(4, 11)}-${canonical.takeLast(2)}"
    }

    private fun checkDigits(base: String): String {
        require(base.length == STUDY_LENGTH + SERIAL_LENGTH)
        val check = 98 - remainder(base + "00")
        return check.toString().padStart(CHECK_LENGTH, '0')
    }

    private fun remainder(value: String): Int {
        var result = 0
        value.forEach { char ->
            require(char.isAsciiDigit())
            result = (result * 10 + (char - '0')) % 97
        }
        return result
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    private val ASCII_WHITESPACE = setOf(' ', '\t', '\n', '\r', '\u000B', '\u000C')
}

data class SyncIdentity(
    val userUuid: String,
    val installationUuid: String,
    val participantId: String,
    val studyId: String
) {
    fun validated(): SyncIdentity {
        val participant = ParticipantCodeValidator.validate(participantId, studyId.takeIf { it.length == 4 })
        require(isIdentityUuid(userUuid) && isIdentityUuid(installationUuid)) { "Identity UUIDs are invalid" }
        require(studyId.isNotBlank() && studyId.length <= 80) { "Study identifier is invalid" }
        return copy(participantId = participant.canonical)
    }
}

private fun isIdentityUuid(value: String): Boolean = runCatching { java.util.UUID.fromString(value) }.isSuccess
