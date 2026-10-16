# R8 rules for apps that use hoshi-card. Applied automatically through consumerProguardFiles.

# Sudachi instantiates its plugins reflectively by class name from the JSON config, and the JRP
# tokenizer reaches package-private Sudachi internals from com.worksap.nlp.sudachi.
-keep class com.worksap.nlp.sudachi.** { *; }

# Sudachi parses its config with javax.json, whose provider is found via ServiceLoader/Class.forName.
-keep class org.glassfish.json.** { *; }
-keep class javax.json.** { *; }

# The tokenizer loads char.def, unk.def and rewrite.def (Java resources under hoshi/card/jrp/sudachi/)
# relative to its own package, and anchors Sudachi's classpath lookups there, so R8 must not rename
# or move it.
-keep,allowoptimization class hoshi.card.jrp.SudachiJrpTokenizer
