package org.terminalkeyboard.app

/** The end of the text, from the wrong word on, and what it should be. */
class Fix(val old: String, val new: String)

/** Mistakes in English that have only one possible correction: "i", missing apostrophes and well-known misspellings. */
object EnglishFixes {
    // Not its, lets, well, were, ill, id, wed, hell, shell or shed, which are words themselves
    private val contractions = (
        "isn't aren't wasn't weren't don't doesn't didn't won't can't couldn't wouldn't shouldn't hasn't haven't " +
            "hadn't mustn't needn't mightn't ain't I'm I've you're they're you've we've they've you'll they'll it'll " +
            "that'll you'd they'd he's she's that's what's who's where's there's here's how's could've should've " +
            "would've might've must've y'all o'clock"
        ).split(' ').associateBy { it.replace("'", "").lowercase() }

    /** Those that [TypoFixer] doesn't find, because more than one letter is wrong or there are two candidates. */
    private val misspellings = mapOf(
        "alot" to "a lot", "collegue" to "colleague", "wierd" to "weird",
        "tommorow" to "tomorrow", "tommorrow" to "tomorrow", "tomorow" to "tomorrow",
        "dosent" to "doesn't", "dosnt" to "doesn't", "tounge" to "tongue", "publically" to "publicly",
        "reccomend" to "recommend", "reccommend" to "recommend", "recomend" to "recommend", "mispell" to "misspell",
        "maintainance" to "maintenance", "libary" to "library", "occurance" to "occurrence", "neccesary" to "necessary",
        "necesary" to "necessary", "embarass" to "embarrass", "accomodate" to "accommodate", "acommodate" to "accommodate",
        "definatly" to "definitely", "definitly" to "definitely", "probaly" to "probably", "probly" to "probably",
        "basicly" to "basically", "priviledge" to "privilege", "suprised" to "surprised",
    )

    /** Newer words that dictionaries don't have. Not mistakes. */
    val newWords = (
        "json yaml toml xml html css sql api cli gui sdk ide gradle maven npm yarn pip backend frontend fullstack repo repos " +
            "config configs admin async sudo grep chmod chown systemd systemctl nginx podman docker kubectl ansible homelab " +
            "btrfs zfs ffmpeg localhost termux vim nano emacs tmux zsh fzf wget curl ssh sftp rsync git github gitlab " +
            "bitbucket kotlin rustc golang webdev devops plugin plugins addon addons dataset datasets chatbot chatbots llm llms " +
            "emoji emojis selfie selfies covid vibe vibes vibing yeet yeeted sus bruh bro bros fam bestie besties simp simping " +
            "stan stans lol lmao lmfao rofl omg omfg wtf tbh idk idc idgaf ngl imo imho afaik fyi btw brb gtg ttyl smh irl " +
            "thx pls plz ily nvm rn hbu wbu hmu dm dms gonna wanna gotta kinda sorta dunno lemme gimme cmon ima imma tryna " +
            "finna nah nope yep yup yeah yea haha hahaha hehe heh hmm hmmm mhm ugh meh oof welp aww ooh ahh umm uhh yay " +
            "crypto bitcoin blockchain podcast podcasts livestream unboxing doomscrolling ghosting rizz cringe ick delulu"
        ).split(" ").toSet()

    private val lastWord = Regex("""(?:^|[\s(\["“‘])([A-Za-z]+(?:['’][A-Za-z]+)?)([.,!?;:)\]"”…]*)$""")

    fun find(text: CharSequence): Fix? {
        val match = lastWord.find(text) ?: return null
        val (word, punctuation) = match.destructured
        val fixed = fix(word)
        return if (fixed == word) null else Fix(word + punctuation, fixed + punctuation)
    }

    private fun fix(word: String): String {
        if (word == "i" || word.startsWith("i'") || word.startsWith("i’")) return "I" + word.drop(1)
        val fixed = contractions[word.lowercase()] ?: misspellings[word.lowercase()] ?: return word
        return when {
            word.all { it.isUpperCase() } -> if (word.length > 3) fixed.uppercase() else word // IM and IVE can be names
            word[0].isUpperCase() -> fixed.replaceFirstChar { it.uppercase() }
            else -> fixed
        }
    }
}
