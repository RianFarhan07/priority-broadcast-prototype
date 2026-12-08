# Jawaban Challenge Questions

## 1. Architecture: kenapa memilih model threading ini?

Setiap broadcast dijalankan sebagai satu background task di `ManagedExecutorService` milik application
server (Jakarta Concurrency). Task itu mengirim pesan satu per satu, sesuai urutan di tabel. Tombol
Start hanya membuat job lalu menyerahkannya ke executor, jadi request AJAX-nya langsung selesai (di
bawah 200 ms saat saya tes). Setelah itu halaman memakai `p:poll` tiap 1 detik untuk membaca progress,
dan poll berhenti sendiri saat broadcast selesai.

**Kenapa managed executor, bukan `new Thread()`:** thread-nya dikelola server. Jumlahnya dibatasi pool,
dan thread dihentikan saat server shutdown atau aplikasi di-undeploy. Di Jakarta EE, aplikasi sebaiknya
tidak membuat thread sendiri.

**Kenapa berurutan, bukan semua customer dikirim paralel:**
- Penerimanya cuma 10, jadi satu broadcast selesai dalam 10–20 detik. Itu cukup.
- Urutan "priority" tetap terjaga.
- Hanya ada satu penulis per broadcast, jadi state yang dibagi antar-thread tetap sederhana.
- Tidak membebani rate limit provider.

**Alternatif yang saya pertimbangkan:**
- `CompletableFuture`: cocok untuk call paralel atau merangkai beberapa langkah async. Pengiriman
  berurutan tidak butuh keduanya.
- `@Asynchronous` (Jakarta Concurrency di CDI bean, atau EJB): hasilnya sama. Saya pilih
  `executor.execute()` secara eksplisit supaya asal thread-nya kelihatan di kode, dan service-nya bisa
  di-unit test dengan `Executor` biasa.
- Server push (`f:websocket`): lebih real-time, tapi bagian yang bergerak lebih banyak. Poll tiap 1
  detik sudah cukup untuk kasus ini.

**Thread safety:**
- Worker tidak pernah menyentuh JSF (`FacesContext`, komponen, atau bean ber-scope). Worker hanya
  mengubah `BroadcastJob`.
- Semua method `BroadcastJob` memakai `synchronized`. Halaman membaca snapshot yang immutable, satu per
  request, jadi progress bar, ringkasan, dan tabel selalu menunjukkan momen yang sama.
- Memulai broadcast adalah check-then-start yang atomic di registry `@SessionScoped`, jadi dua tab tidak
  bisa memulai dua broadcast.
- `finish()` dijalankan di blok `finally`, jadi broadcast selalu berakhir tanpa pesan yang tertinggal di
  status PENDING atau SENDING, termasuk kalau thread di-interrupt atau ada error tak terduga.

**Scope:** form memakai `@ViewScoped` karena milik satu tab. Broadcast yang sedang berjalan disimpan di
registry `@SessionScoped`, jadi tetap jalan walau halaman di-refresh, dan tab lain ikut memantau, bukan
memulai broadcast baru.

## 2. Scalability: kalau penerimanya 50.000

Kalau dikirim satu per satu, 50.000 × ±1,5 detik itu sekitar 21 jam. Selain itu semua state ada di
memori, jadi kalau server restart, broadcast-nya hilang. Yang akan saya ubah:

1. **Simpan state di database.** Tabel `broadcast` dan tabel `broadcast_message` dengan satu baris per
   penerima (status, jumlah percobaan, waktu). Progress tidak lagi disimpan di session.
2. **Pakai durable queue** (JMS, Kafka, RabbitMQ, atau SQS). Aksi Start hanya menyimpan broadcast dan
   memasukkan pesan ke queue secara batch. Worker terpisah memproses queue dengan concurrency yang
   dibatasi, dan jumlah instance-nya bisa ditambah (scale out).
3. **Kendalikan beban.** Batasi jumlah consumer dan thread pool, lalu pasang rate limiter per provider,
   supaya satu broadcast besar tidak menghabiskan resource server atau kuota provider.
4. **Buat pengiriman idempotent.** Unique key per `(broadcast_id, recipient_id)`, supaya retry atau
   pesan queue yang dikirim ulang tidak membuat pesan dobel.
5. **Ubah UI.** Tampilkan angka agregat (terkirim, gagal, menunggu) dari database, bukan 50.000 baris,
   dan pakai `LazyDataModel` dengan pagination untuk detailnya.
6. **Tambah observability.** Metrics untuk throughput, failure rate, dan latency, log yang mencantumkan
   broadcast id, dan alert.

Dengan begitu, "priority" juga bisa jadi fitur sungguhan, misalnya queue terpisah untuk broadcast yang
mendesak.

## 3. Resilience: menangani rate limit tanpa kehilangan pesan

1. **Bedakan jenis error.** Rate limit (HTTP 429), error 5xx, dan timeout sifatnya sementara, jadi bisa
   di-retry. Error seperti nomor telepon tidak valid sifatnya permanen, jadi langsung ditandai FAILED.
2. **Tunggu sebelum mencoba lagi.** Saat dapat 429, tunggu sesuai header `Retry-After`. Kalau header itu
   tidak ada, pakai exponential backoff dengan jitter dan batas maksimal percobaan.
3. **Pesan yang menunggu tidak boleh hanya ada di memori.** Pesan disimpan dulu (baris database atau
   pesan di queue) sebelum dikirim. Pesan yang kena rate limit tetap di queue dengan status seperti
   `RETRY_SCHEDULED` dan waktu percobaan berikutnya, jadi tidak hilang walau server crash atau restart.
4. **Dead-letter queue.** Kalau percobaan terakhir tetap gagal, pesan masuk dead-letter queue, alert
   dikirim, dan pesan bisa dikirim ulang secara manual.
5. **Hindari kena limit sejak awal.** Token bucket menjaga laju kirim di bawah limit provider, dan
   seluruh sistem memperlambat lajunya saat mulai menerima 429 (adaptive throttling atau circuit
   breaker), bukan semua worker retry bersamaan.

**Trade-off:** retry setelah timeout bisa membuat pesan terkirim dua kali, karena provider mungkin sudah
menerima call pertama. Ini disebut at-least-once delivery. Idempotency key, atau message id dari
provider, mengurangi pesan dobel. Exactly-once tidak bisa dijamin kecuali provider mendukungnya.
