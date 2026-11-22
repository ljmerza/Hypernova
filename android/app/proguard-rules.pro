# Modified by Leonardo Merza, 2026. See NOTICE.
# R8 rules for the release build of the app.
#
# app/build.gradle.kts applies this file to release builds, on top of Android's
# proguard-android-optimize.txt and the rules that libraries ship themselves
# (Compose, AndroidX, Haze, OkHttp and Okio each bring their own). Components
# named in the manifest are kept by the rules AAPT2 generates.
#
# Only code reached by name, which R8 cannot follow, belongs here; keep the list short.

# Readable crash traces: keep line numbers and report every source file as
# "SourceFile". The mapping file shipped with each release,
# dist/hypernova-mapping.txt (from ./gradlew :app:distRelease), maps the renamed
# classes back.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Deliberately absent, because something else already keeps them:
# - methods marked @JavascriptInterface, which the shared terminal's page calls
#   (ui/term/TerminalScreen.kt),
# - enum values() and valueOf(), since stored names are read back by the
#   connection log and the widget,
# - Parcelable CREATOR fields.
#   proguard-android-optimize.txt keeps all three of these.
# - ViewModel constructors, kept by Lifecycle's own rules.
# - kotlinx.coroutines' Main dispatcher, loaded through ServiceLoader and kept
#   by that library's rules.
#
# The app uses no Kotlin reflection, no Gson-style reflection and no
# getIdentifier(), so neither Kotlin metadata nor resources need keeping.
