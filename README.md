# hoshi-card

The card-enrichment layer shared by [Hoshi Reader](https://github.com/steindekker/Hoshi-Reader-Android)
and [chimahon](https://github.com/steindekker/chimahon), so both apps create exactly the same Anki
cards. It is an Android library (package `hoshi.card`) with no DI framework, no UI and no app
resources: plain constructors, `StateFlow` state, and failures as enums that each app turns into its
own messages.

What it contains:

- **Card fields** (`hoshi.card`): the hoshi-card handlebars, `CardEnrichment` (protect/fill around
  the host's own handlebar renderer) and `HoshiCardEnricher`, the entry point that returns a card's
  values.
- **Enrichment pack** (`hoshi.card.pack`): format 2 as written by `hoshi-pack-builder`, the SQLite
  source, lookup, and `EnrichmentPack`, which downloads and updates the pack (resumable, size and
  SHA-256 checked, versioned) and parses its example sentences.
- **Sentence model** (`hoshi.card.jrp`): `JrpSentenceModel`, the on-device JRP furigana and pitch
  markup on Java Sudachi, with Sudachi's char.def, unk.def and rewrite.def bundled.
- **Hoshi note type** (`hoshi.card.notetype`): fields, card template and CSS (library assets), and
  the default field mapping.
- **Setup catalog** (`hoshi.card.setup`): the `setup.json` model and parser, verified resumable
  downloads, the token-adding connection opener, and `HoshiCardInstaller`, which installs the
  sentence model and the pack from a catalog.

## Fields

| Handlebar | Source | Without a pack row |
| --- | --- | --- |
| `{definition}` | pack | `{glossary-first}` |
| `{definition-source}` | pack | `{glossary-first-dictionary}` |
| `{pitch-graph}` | pack | `{pitch-accent-graphs}` |
| `{frequency-rank}` | pack | `{frequency-harmonic-rank}` |
| `{example-sentences}` | pack | empty |
| `{sentence-pitch}` | computed on the device from the mining sentence | the plain sentence |

The fallbacks are Hoshi Reader's handlebar names; pass your own map to `HoshiCardEnricher`. Matching
is by this exact list. The Hoshi card's tags are just `hoshi`.

## Including it in an app

Add the repository as a submodule or a sibling checkout and include it as a module:

```kotlin
// settings.gradle.kts
include(":hoshi-card")
project(":hoshi-card").projectDir = file("third_party/hoshi-card")

// app/build.gradle.kts
dependencies { implementation(project(":hoshi-card")) }
```

The build script declares no plugin versions. The Android Gradle plugin and Kotlin come from the
host build's classpath (root `plugins { ... apply false }` or `buildSrc`). With AGP 9 the library
uses AGP's built-in Kotlin. With AGP 8, or with `android.builtInKotlin=false`, it applies
`org.jetbrains.kotlin.android`, which must then be on the host's classpath. No serialization
compiler plugin is needed. The library declares its own dependency versions (Sudachi 0.7.5,
kotlinx-serialization-json, kotlinx-coroutines). It declares no repositories, so the host needs
`google()` and `mavenCentral()`. R8 keep rules for Sudachi and the tokenizer ship in
`consumer-rules.pro`.

Run the JVM tests from the host: `./gradlew :hoshi-card:testDebugUnitTest`.

## Using it

```kotlin
val dir = File(context.filesDir, EnrichmentPackFormat.DIRECTORY)
val connections = SetupServerConnections(catalogUrl, token) // adds X-Hoshi-Token for the catalog host
val sentenceModel = JrpSentenceModel.inDirectory(dir)
val pack = EnrichmentPack(dir, settings, appScope, Dispatchers.IO, sentenceModel, connections::open)

// First run: read the catalog, install the sentence model and the pack.
val manifest = SetupCatalogClient(catalogUrl, connections::open).manifest()
HoshiCardInstaller(sentenceModel, pack, connections::open).install(catalogUrl, manifest) { step, percent -> }

// Mining (off the main thread): protect, render with your renderer, fill.
val enrichment = HoshiCardEnricher(pack).enrich(expression, reading, sentence, fieldTemplates)
val value = enrichment.fill(render(enrichment.protect(template)))

// Note type and default mapping.
val spec = HoshiNoteType.spec(context)
val mapping = HoshiNoteType.DefaultFieldMapping
```

## License

GPL-3.0, like Hoshi Reader, from which this code was extracted.
