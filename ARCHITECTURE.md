# Aether Agent — Mimari Dokümanı (v1.0)

## 1. Kök Problem ve Hedef
Önceki `rustdive` prototipi Shizuku shell üzerinden `uiautomator dump` (~1 sn) ve `screencap` (~700 ms) kullandığı için hem gecikmeli çalışıyor hem de çok adımlı web/manga sitelerinde ve oyun tahtalarında bağlam kaybı ("sapıtma") yaşıyordu.

**Aether**, sıfır sabit maliyet (100% BYOK + Local-First) kısıtı altında:
1. Yerel algıyı `<50ms`'ye indirir (`AccessibilityService` olay akışı).
2. Sürekli pahalı video akışı yerine **isteğe bağlı, uyarlanabilir algı yükseltmesi** kullanır.
3. Çok adımlı görevlerde ajan sapıtmasını önleyen deterministik bir **Anti-Sapıtma Çekirdeği** barındırır.

## 2. Anti-Sapıtma (Zero-Hallucination) Çekirdeği
Ajanın web sitelerinde (ör. manga listeleri) veya uygulamalarda kaybolmasını engelleyen 4 mekanizma:

1. **Yapısal Çalışma Belleği (`WorkingMemory`):**
   - LLM'e son 10 ekranın ham XML'i gönderilmez (token israfı ve bağlam çürümesini önler).
   - Yalnızca **son 2 ekranın delta özeti** + kalıcı `WorkingMemory` (ana hedef, şu ana kadar doğrulanmış bulgular, ziyaret edilen ekran hash'leri, başarısız koordinat/öğe kara listesi) gönderilir.
2. **Reklam & Yönlendirme Kalkanı (`NavigationGuard`):**
   - Her aksiyon sonrası ön plan paket adı (`packageName`) ve tarayıcı URL'si kontrol edilir.
   - Ajan beklenmedik bir uygulamaya (ör. Play Store reklamı) veya reklam sekmesine sıçradıysa LLM'e sormadan deterministik olarak geri döner (`GLOBAL_ACTION_BACK`) ve o koordinatı kara listeye ekler.
3. **3 Katmanlı Uyarlanabilir Algı Yükseltmesi:**
   - **Seviye 0 (0 Ekran Tıklaması / 0 Görsel Token):** Yerel uzman eklentiler — Akıllı Web/DOM Okuyucu (manga/haber/liste aramaları için doğrudan reklamdan arındırılmış HTML çekimi) ve Stockfish 19 Satranç Motoru.
   - **Seviye 1 (~300–500 Token, <30ms):** Native `AccessibilityService` + Delta UI Pruner (görünmez/reklam düğümlerini temizler).
   - **Seviye 2 (Yalnızca Gerektiğinde):** `MediaProjection` sıcak kare tamponu üzerinden sıkıştırılmış 720p WebP + Set-of-Mark (SoM) numaralı kutucuklar.
4. **Deterministik Güvenlik Freni (`ActionGuard`):**
   - "Gönder", "Satın Al", "Öde", "Sil", "Onayla" gibi geri dönüşsüz eylemlerden önce yerel kural motoru yürütmeyi durdurur ve kullanıcıya 3 saniyelik onay kartı gösterir.

## 3. 3 Günlük Fazlı İnşa Planı ve Doğrulama Kapıları

- **Faz 0 (Temel):** Çok modüllü Gradle iskeleti, Claude tasarım tokenları, `WorkingMemory` birim testleri, CI/APK derleme yapılandırması.
- **Gün 1 (Faz 1A & 1B):** Claude-grade sohbet & ayarlar ekranı, şifreli BYOK kasa, native `AccessibilityService` Delta Pruner, `MediaProjection` sıcak tampon + dokunma/kaydırma motoru + opsiyonel Shizuku adaptörü.
- **Gün 2 (Faz 2A & 2B):** Anti-Sapıtma ajan döngüsü, çoklu BYOK LLM istemcisi (Gemini/DeepSeek/OpenRouter), Akıllı Web/Manga Okuyucu eklentisi, Skydive-tarzı şeffaf HUD (hedef halkası, Dynamic Pill, Kill Switch, Barge-In) ve ücretsiz sesli komut.
- **Gün 3 (Faz 3A & 3B):** Stockfish 19 Satranç Eklentisi (0-token hamle + HUD üzerinde en iyi hamle oku), 0-token öğrenilmiş rutin kaydedici, yerel crash/hata günlüğü, R8 optimizasyonu ve Release APK hattı.
