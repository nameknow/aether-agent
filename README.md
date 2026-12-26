# Aether Agent

Sıfır maliyetli (100% BYOK & Local-First), Claude tasarım felsefesine sahip, isteğe bağlı Skydive-tarzı görsel HUD ve anti-sapıtma (anti-hallucination) durum motoruyla güçlendirilmiş yeni nesil Android ekran ajanı.

## Temel İlkeler
- **Sıfır Maliyet & BYOK:** Zorunlu bulut sunucusu, abonelik veya ücretli telemetri yok. Gemini ücretsiz katman, DeepSeek, OpenRouter ve yerel 0-token motorlarla çalışır.
- **Anti-Sapıtma Motoru:** Kaydırmalı pencere (Sliding Window), yapısal `WorkingMemory` (hedef, toplanan veriler, başarısız aksiyon kara listesi), reklam/yönlendirme kalkanı ve deterministik `ActionGuard`.
- **Akıllı Web & Manga Okuyucu:** Bilgi bulma görevlerinde tarayıcıda reklamlara tıklamak yerine önce doğrudan HTML/DOM ayrıştırıcıyla 0 tıklamada sonucu çıkarır; gerektiğinde ekrana geçer.
- **0-Token Yerel Eklentiler (Plugins):** Satranç (Stockfish 19 UCI + HUD ok çizimi) ve benzeri görevler tek bir LLM tokenı harcamadan cihazda çalışır.
- **3 Katmanlı Uyarlanabilir Algı:** Native `AccessibilityService` (Delta UI ağacı) → Hedefli `MediaProjection` + Set-of-Mark WebP → Opsiyonel Shizuku Turbo.

## Modüller
- `:app` — Android uygulaması, servisler ve giriş noktası
- `:core:ui` — Claude esintili Jetpack Compose tasarım sistemi (Light/Dark tokenlar)
- `:core:agent` — Anti-sapıtma durum makinesi, `WorkingMemory`, `LoopDetector`, `ActionGuard`
- `:core:perception` — Delta UI ağacı modelleri ve ekran farkı ayrıştırıcısı
- `:core:action` — Eylem sözleşmeleri ve yürütme sonuçları
- `:core:llm` — Çoklu BYOK sağlayıcı arayüzü (Gemini, DeepSeek, Claude, OpenRouter)
- `:core:plugins` — 0-token yerel uzman eklentileri (Satranç/Stockfish 19, Akıllı Web Okuyucu)
