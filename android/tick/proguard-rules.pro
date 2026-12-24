# R8 rules for the app (release and preview builds). Compose, Room, kotlinx.serialization and coroutines bring their
# own rules; add a rule here only for something R8 cannot see, with a line saying why.

# Readable stack traces from a shrunk build: keep line numbers, hide the original file names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
