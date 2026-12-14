# X Pro Player — regras de ProGuard/R8. Quem minifica é o build "teste"
# (v2.9, o APK que vai pro aparelho do Willian); release segue sem minify.
-keepattributes Signature
# kotlinx.serialization
-keepclassmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class ** { *; }
# Modelos da API Xtream/TMDB/Firebase (serialização por reflexão gerada)
-keep class com.streamplayer.app.integrations.** { *; }
# Cast: o framework lê o provedor de opções pelo NOME no manifest.
-keep class com.streamplayer.app.feature.player.XProCastOptionsProvider { *; }
# Enums persistidos pelo nome no DataStore (tema, decoder, buffer...):
# renomear constante apagaria a configuração salva do cliente.
-keep enum com.streamplayer.** { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
# Workers do WorkManager são instanciados por reflexão.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
