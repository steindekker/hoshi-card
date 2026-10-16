package hoshi.card.notetype

import android.content.Context
import hoshi.card.HoshiCardFields

/** A note type an app can create in the collection: fields in order, one card template and its CSS. */
data class NoteTypeSpec(
    val name: String,
    val fields: List<String>,
    val cardName: String,
    val front: String,
    val back: String,
    val css: String,
)

/**
 * The Hoshi note type every hoshi-card app mines into. The card design ships in this library's
 * assets under [AssetDirectory].
 */
object HoshiNoteType {
    const val Name = "Hoshi"
    const val CardName = "Hoshi"

    /** The tag a Hoshi card gets; the format's tags are just this. */
    const val DefaultTag = "hoshi"

    /** Asset directory (inside the merged APK assets) holding front.html, back.html and style.css. */
    const val AssetDirectory = "hoshi-card/note-type"

    val Fields: List<String> = listOf(
        "Term",
        "Reading",
        "Furigana",
        "Sentence",
        "SentenceFurigana",
        "Cloze Before",
        "Cloze Inside",
        "Cloze After",
        "Meaning",
        "Expanded Meaning",
        "Collapsed Meaning",
        "Notes",
        "Context",
        "Frequency",
        "Pitch Accent",
        "Image",
        "Term Audio",
        "Sentence Audio",
        "Original Meaning",
        "Definition Source",
        "Examples",
    )

    /**
     * The default field mapping: Yomitan-style handlebars (Hoshi Reader's names) plus the
     * hoshi-card fields. Fields not listed stay empty.
     */
    val DefaultFieldMapping: Map<String, String> = mapOf(
        "Term" to "{expression}",
        "Reading" to "{reading}",
        "Furigana" to "{furigana-plain}",
        "Sentence" to "{${HoshiCardFields.SentencePitch}}",
        "SentenceFurigana" to "{sentence}",
        "Cloze Before" to "{cloze-prefix}",
        "Cloze Inside" to "{cloze-body}",
        "Cloze After" to "{cloze-suffix}",
        "Meaning" to "{${HoshiCardFields.Definition}}",
        "Context" to "{document-title}",
        "Frequency" to "{${HoshiCardFields.FrequencyRank}}",
        "Pitch Accent" to "{${HoshiCardFields.PitchGraph}}",
        "Image" to "{image}",
        "Term Audio" to "{audio}",
        "Sentence Audio" to "{sentence-audio}",
        "Definition Source" to "{${HoshiCardFields.DefinitionSource}}",
        "Examples" to "{${HoshiCardFields.ExampleSentences}}",
    )

    /** The spec with the card design read from this library's assets. Blocking. */
    fun spec(context: Context): NoteTypeSpec =
        spec { path -> context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }

    /** The spec with the card design read by [readAsset] (an asset path such as `hoshi-card/note-type/front.html`). */
    fun spec(readAsset: (String) -> String): NoteTypeSpec = NoteTypeSpec(
        name = Name,
        fields = Fields,
        cardName = CardName,
        front = readAsset("$AssetDirectory/front.html"),
        back = readAsset("$AssetDirectory/back.html"),
        css = readAsset("$AssetDirectory/style.css"),
    )
}
