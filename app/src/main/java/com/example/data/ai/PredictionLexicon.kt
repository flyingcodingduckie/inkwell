package com.example.data.ai

/**
 * Lightweight embedded lexicon providing instant zero-latency 3-slot keyboard predictions
 * (typo correction, prefix word completion, and common next-word suggestions).
 */
object PredictionLexicon {

    private val highFrequencyWords = listOf(
        "the", "and", "that", "have", "for", "not", "with", "you", "this", "but",
        "from", "they", "would", "there", "their", "what", "about", "which", "when", "make",
        "like", "time", "just", "know", "take", "people", "into", "your", "good", "some",
        "could", "them", "other", "than", "then", "now", "look", "only", "come", "over",
        "think", "also", "back", "after", "work", "first", "well", "even", "want", "because",
        "these", "give", "most", "thanks", "thank", "please", "hello", "morning", "afternoon",
        "tomorrow", "yesterday", "today", "meeting", "schedule", "project", "update", "email",
        "message", "review", "confirm", "follow", "question", "questions", "available", "great",
        "happy", "sorry", "appreciate", "looking", "forward", "sounds", "perfect", "quickly",
        "probably", "definitely", "really", "always", "never", "before", "between", "should",
        "might", "still", "where", "while", "through", "something", "everything", "nothing",
        "everyone", "someone", "important", "different", "possible", "ready", "better", "later",
        "again", "send", "share", "check", "write", "draft", "notes", "team", "plan", "right"
    )

    private val nextWordBigrams: Map<String, List<String>> = mapOf(
        "thank" to listOf("you", "you!", "so"),
        "thanks" to listOf("for", "so", "again"),
        "looking" to listOf("forward", "at", "good"),
        "forward" to listOf("to", "with", "and"),
        "please" to listOf("let", "find", "send"),
        "let" to listOf("me", "us", "them"),
        "me" to listOf("know", "when", "a"),
        "hope" to listOf("you", "this", "everything"),
        "i" to listOf("am", "would", "have"),
        "i'm" to listOf("happy", "sorry", "looking"),
        "sounds" to listOf("good", "great", "like"),
        "good" to listOf("morning", "afternoon", "idea"),
        "sorry" to listOf("for", "about", "I"),
        "just" to listOf("wanted", "checking", "a"),
        "wanted" to listOf("to", "you", "this"),
        "can" to listOf("you", "we", "I"),
        "could" to listOf("you", "we", "I"),
        "would" to listOf("love", "be", "like"),
        "have" to listOf("a", "any", "time"),
        "any" to listOf("questions", "updates", "time"),
        "the" to listOf("meeting", "team", "update"),
        "to" to listOf("hear", "meet", "follow"),
        "follow" to listOf("up", "through", "along"),
        "up" to listOf("on", "with", "soon")
    )

    sealed class Candidate {
        abstract val label: String
        data class TypoFix(val typo: String, val correction: String) : Candidate() {
            override val label: String = "$typo → $correction"
        }
        data class Completion(val prefix: String, val word: String) : Candidate() {
            override val label: String = word
        }
        data class NextWord(val word: String) : Candidate() {
            override val label: String = word
        }
    }

    fun suggest(
        textBeforeCursor: String,
        ignoredWords: Set<String>,
        personalWords: List<String>,
        maxCount: Int = 3
    ): List<Candidate> {
        if (textBeforeCursor.isEmpty()) return emptyList()
        val endsWithWhitespace = textBeforeCursor.last().isWhitespace()
        val results = mutableListOf<Candidate>()

        val typo = QuickSpellHelper.findLastWordSuggestion(textBeforeCursor, ignoredWords)
        if (typo != null) {
            results.add(Candidate.TypoFix(typo.typo, typo.correction))
        }

        if (endsWithWhitespace) {
            val prevWord = textBeforeCursor.trimEnd()
                .takeLastWhile { it.isLetter() || it == '\'' }
                .lowercase()
            val nexts = nextWordBigrams[prevWord] ?: listOf("the", "to", "and")
            for (next in nexts) {
                if (results.size >= maxCount) break
                if (results.none { it.label.equals(next, ignoreCase = true) }) {
                    results.add(Candidate.NextWord(next))
                }
            }
        } else {
            val prefix = textBeforeCursor.takeLastWhile { it.isLetter() || it == '\'' }
            if (prefix.length >= 2) {
                val lowerPrefix = prefix.lowercase()
                val matches = (personalWords + highFrequencyWords)
                    .distinctBy { it.lowercase() }
                    .filter {
                        val lw = it.lowercase()
                        lw.startsWith(lowerPrefix) && lw != lowerPrefix
                    }
                    .take(maxCount + 1)

                for (match in matches) {
                    if (results.size >= maxCount) break
                    val formatted = if (prefix.first().isUpperCase() && match.first().isLowerCase()) {
                        match.replaceFirstChar { it.uppercase() }
                    } else {
                        match
                    }
                    if (results.none {
                            it is Candidate.TypoFix && it.correction.equals(formatted, ignoreCase = true)
                        }
                    ) {
                        results.add(Candidate.Completion(prefix, formatted))
                    }
                }
            }
        }

        return results.take(maxCount)
    }
}
