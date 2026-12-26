# ADR-001: Saf Kotlin + Jetpack Compose + Yerel Binary Eklenti Mimarisi

- **Durum:** Kabul Edildi (2026-12-26)
- **Bağlam:** `nameknow/rustdive` Rust+JNI+Shizuku shell mimarisiyle geliştirildi ancak JNI derleme karmaşıklığı, `uiautomator dump` gecikmesi (~1 sn) ve Android overlay/IME entegrasyonu sürtünmesi yaşandı.

## Karar
1. Uygulama çekirdeği ve arayüzü **%100 Kotlin + Jetpack Compose + Coroutines/Flow** olarak inşa edilir.
2. Çekirdek iş mantığı (`:core:agent`, `:core:llm`, `:core:plugins`, `:core:perception`, `:core:action`) **saf JVM modülleri** olarak tutulur; böylece emülatör olmadan milisaniyeler içinde birim test edilir.
3. Ağır deterministik motorlar (Stockfish 19 gibi) JNI köprüsü yazmak yerine standart **UCI stdin/stdout** protokolüyle `jniLibs/arm64-v8a/libstockfish.so` native binary süreci olarak bağlanır.

## Sonuçlar
- **Artılar:** 3x daha hızlı CI/APK derlemesi, sıfır JNI bellek çökmesi, doğrudan Android Accessibility/MediaProjection erişimi, Claude kalitesinde akıcı Compose UI.
- **Ödünleşimler:** Özel Rust algoritmaları gerekirse ayrı native binary olarak paketlenmelidir.
