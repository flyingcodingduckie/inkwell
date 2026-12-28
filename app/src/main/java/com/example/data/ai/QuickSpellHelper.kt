package com.example.data.ai

/**
 * Zero-latency on-device typo lookup for instant keyboard toolbar feedback
 * while the user types (before tapping the full AI grammar Check button).
 */
object QuickSpellHelper {
    private val commonTypos = mapOf(
        "teh" to "the",
        "adn" to "and",
        "recieve" to "receive",
        "recieved" to "received",
        "seperate" to "separate",
        "definately" to "definitely",
        "definatly" to "definitely",
        "alot" to "a lot",
        "untill" to "until",
        "occured" to "occurred",
        "occuring" to "occurring",
        "adress" to "address",
        "becuase" to "because",
        "beacuse" to "because",
        "wierd" to "weird",
        "acheive" to "achieve",
        "beleive" to "believe",
        "calender" to "calendar",
        "tommorow" to "tomorrow",
        "tomorow" to "tomorrow",
        "embarass" to "embarrass",
        "goverment" to "government",
        "independant" to "independent",
        "knowlege" to "knowledge",
        "mispell" to "misspell",
        "neccessary" to "necessary",
        "noticable" to "noticeable",
        "persue" to "pursue",
        "posession" to "possession",
        "refered" to "referred",
        "relevent" to "relevant",
        "succesful" to "successful",
        "truely" to "truly",
        "writting" to "writing",
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "im" to "I'm",
        "ive" to "I've",
        "youre" to "you're",
        "didnt" to "didn't",
        "isnt" to "isn't",
        "wasnt" to "wasn't",
        "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't",
        "couldnt" to "couldn't",
        "doesnt" to "doesn't",
        "thier" to "their",
        "freind" to "friend",
        "frend" to "friend",
        "buisness" to "business",
        "arguement" to "argument",
        "begining" to "beginning",
        "comittee" to "committee",
        "concious" to "conscious",
        "enviroment" to "environment",
        "existance" to "existence",
        "foriegn" to "foreign",
        "gratefull" to "grateful",
        "happend" to "happened",
        "liason" to "liaison",
        "maintainance" to "maintenance",
        "millenium" to "millennium",
        "mischevious" to "mischievous",
        "oppertunity" to "opportunity",
        "peice" to "piece",
        "playwrite" to "playwright",
        "priviledge" to "privilege",
        "pronounciation" to "pronunciation",
        "recomend" to "recommend",
        "rythm" to "rhythm",
        "shedule" to "schedule",
        "suprise" to "surprise",
        "throught" to "through",
        "whereever" to "wherever",
        "wich" to "which"
    )

    data class TypoSuggestion(val typo: String, val correction: String)

    fun findLastWordSuggestion(textBeforeCursor: String, ignoredWords: Set<String>): TypoSuggestion? {
        if (textBeforeCursor.isBlank()) return null
        val trimmed = textBeforeCursor.trimEnd()
        val lastToken = trimmed.takeLastWhile { it.isLetter() || it == '\'' }
        if (lastToken.isEmpty()) return null
        val lower = lastToken.lowercase()
        if (lower in ignoredWords) return null
        val replacement = commonTypos[lower] ?: return null
        val matchedCase = if (lastToken.first().isUpperCase() && replacement.first().isLowerCase()) {
            replacement.replaceFirstChar { it.uppercase() }
        } else {
            replacement
        }
        return TypoSuggestion(lastToken, matchedCase)
    }
}
