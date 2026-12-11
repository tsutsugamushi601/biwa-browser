# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

## Main toolbar buttons (tooltips and alt text for images)

pdfjs-previous-button =
    .title = Halaman Sebelumnya
pdfjs-previous-button-label = Sebelumnya
pdfjs-next-button =
    .title = Halaman Selanjutnya
pdfjs-next-button-label = Selanjutnya

# .title: Tooltip for the pageNumber input.
pdfjs-page-input =
    .title = Halaman

# Variables:
#   $pagesCount (Number) - the total number of pages in the document
# This string follows an input field with the number of the page currently displayed.
pdfjs-of-pages = dari { $pagesCount }

# Variables:
#   $pageNumber (Number) - the currently visible page
#   $pagesCount (Number) - the total number of pages in the document
pdfjs-page-of-pages = ({ $pageNumber } dari { $pagesCount })

pdfjs-zoom-out-button =
    .title = Perkecil
pdfjs-zoom-out-button-label = Perkecil
pdfjs-zoom-in-button =
    .title = Perbesar
pdfjs-zoom-in-button-label = Perbesar
pdfjs-zoom-select =
    .title = Perbesaran
pdfjs-presentation-mode-button =
    .title = Beralih ke Mode Presentasi
pdfjs-presentation-mode-button-label = Mode Presentasi
pdfjs-open-file-button =
    .title = Buka Berkas
pdfjs-open-file-button-label = Buka
pdfjs-print-button =
    .title = Cetak
pdfjs-print-button-label = Cetak
pdfjs-save-button =
    .title = Simpan
pdfjs-save-button-label = Simpan

# Used in Firefox for Android as a tooltip for the download button (“download” is a verb).
pdfjs-download-button =
    .title = Unduh

# Used in Firefox for Android as a label for the download button (“download” is a verb).
# Length of the translation matters since we are in a mobile context, with limited screen estate.
pdfjs-download-button-label = Unduh

pdfjs-bookmark-button =
    .title = Halaman Ini (Lihat URL dari Halaman Ini)
pdfjs-bookmark-button-label = Halaman Ini

##  Secondary toolbar and context menu

pdfjs-tools-button =
    .title = Alat

pdfjs-tools-button-label = Alat
pdfjs-first-page-button =
    .title = Ke Halaman Pertama
pdfjs-first-page-button-label = Ke Halaman Pertama
pdfjs-last-page-button =
    .title = Ke Halaman Terakhir
pdfjs-last-page-button-label = Ke Halaman Terakhir
pdfjs-page-rotate-cw-button =
    .title = Putar Searah Jarum Jam
pdfjs-page-rotate-cw-button-label = Putar Searah Jarum Jam
pdfjs-page-rotate-ccw-button =
    .title = Putar Berlawanan Jarum Jam
pdfjs-page-rotate-ccw-button-label = Putar Berlawanan Jarum Jam
pdfjs-cursor-text-select-tool-button =
    .title = Aktifkan Alat Pemilih Teks
pdfjs-cursor-text-select-tool-button-label = Alat Pemilih Teks
pdfjs-cursor-hand-tool-button =
    .title = Aktifkan Alat Tangan
pdfjs-cursor-hand-tool-button-label = Alat Tangan
pdfjs-scroll-page-button =
    .title = Gunakan Pengguliran Halaman
pdfjs-scroll-page-button-label = Pengguliran Halaman
pdfjs-scroll-vertical-button =
    .title = Gunakan Pengguliran Vertikal
pdfjs-scroll-vertical-button-label = Pengguliran Vertikal
pdfjs-scroll-horizontal-button =
    .title = Gunakan Pengguliran Horisontal
pdfjs-scroll-horizontal-button-label = Pengguliran Horisontal
pdfjs-scroll-wrapped-button =
    .title = Gunakan Pengguliran Terbungkus
pdfjs-scroll-wrapped-button-label = Pengguliran Terbungkus
pdfjs-spread-none-button =
    .title = Jangan gabungkan sebaran halaman
pdfjs-spread-none-button-label = Tanpa Sebaran
pdfjs-spread-odd-button =
    .title = Gabungkan sebaran halaman dimulai dengan halaman bernomor ganjil
pdfjs-spread-odd-button-label = Sebaran Ganjil
pdfjs-spread-even-button =
    .title = Gabungkan sebaran halaman dimulai dengan halaman bernomor genap
pdfjs-spread-even-button-label = Sebaran Genap

## Document properties dialog

pdfjs-document-properties-button =
    .title = Properti Dokumen…
pdfjs-document-properties-button-label = Properti Dokumen…
pdfjs-document-properties-file-name = Nama berkas:
pdfjs-document-properties-file-size = Ukuran berkas:

# Variables:
#   $kb (Number) - the PDF file size in kilobytes
#   $b (Number) - the PDF file size in bytes
pdfjs-document-properties-size-kb = { NUMBER($kb, maximumSignificantDigits: 3) } KB ({ $b } bita)

# Variables:
#   $mb (Number) - the PDF file size in megabytes
#   $b (Number) - the PDF file size in bytes
pdfjs-document-properties-size-mb = { NUMBER($mb, maximumSignificantDigits: 3) } MB ({ $b } bita)

pdfjs-document-properties-title = Judul:
pdfjs-document-properties-author = Penulis:
pdfjs-document-properties-subject = Subjek:
pdfjs-document-properties-keywords = Kata kunci:
pdfjs-document-properties-creation-date = Tanggal Dibuat:
pdfjs-document-properties-modification-date = Tanggal Diubah:

# Variables:
#   $dateObj (Date) - the creation/modification date and time of the PDF file
pdfjs-document-properties-date-time-string = { DATETIME($dateObj, dateStyle: "short", timeStyle: "medium") }

pdfjs-document-properties-creator = Pembuat:
pdfjs-document-properties-producer = Penghasil PDF:
pdfjs-document-properties-version = Versi PDF:
pdfjs-document-properties-page-count = Jumlah Halaman:
pdfjs-document-properties-page-size = Ukuran Halaman:
pdfjs-document-properties-page-size-unit-inches = in
pdfjs-document-properties-page-size-unit-millimeters = mm
pdfjs-document-properties-page-size-orientation-portrait = potret
pdfjs-document-properties-page-size-orientation-landscape = lanskap
pdfjs-document-properties-page-size-name-a-three = A3
pdfjs-document-properties-page-size-name-a-four = A4
pdfjs-document-properties-page-size-name-letter = Letter
pdfjs-document-properties-page-size-name-legal = Legal

## Variables:
##   $width (Number) - the width of the (current) page
##   $height (Number) - the height of the (current) page
##   $unit (String) - the unit of measurement of the (current) page
##   $name (String) - the name of the (current) page
##   $orientation (String) - the orientation of the (current) page

pdfjs-document-properties-page-size-dimension-string = { $width } × { $height } { $unit } ({ $orientation })
pdfjs-document-properties-page-size-dimension-name-string = { $width } × { $height } { $unit } ({ $name }, { $orientation })

##

# The linearization status of the document; usually called "Fast Web View" in
# English locales of Adobe software.
pdfjs-document-properties-linearized = Tampilan Web Cepat:
pdfjs-document-properties-linearized-yes = Ya
pdfjs-document-properties-linearized-no = Tidak
pdfjs-document-properties-close-button = Tutup

## Print

pdfjs-print-progress-message = Menyiapkan dokumen untuk pencetakan…

# Variables:
#   $progress (Number) - percent value
pdfjs-print-progress-percent = { $progress }%

pdfjs-print-progress-close-button = Batal
pdfjs-printing-not-supported = Peringatan: Pencetakan tidak didukung sepenuhnya oleh peramban ini.
pdfjs-printing-not-ready = Peringatan: PDF belum dimuat sepenuhnya untuk dicetak.

## Tooltips and alt text for side panel toolbar buttons

pdfjs-current-outline-item-button =
    .title = Temukan Item Kerangka Saat Ini
pdfjs-current-outline-item-button-label = Item Kerangka Saat Ini
pdfjs-findbar-button =
    .title = Cari dalam Dokumen
pdfjs-findbar-button-label = Cari
pdfjs-additional-layers = Lapisan Tambahan

## Thumbnails panel item (tooltip and alt text for images)

# Variables:
#   $page (Number) - the page number
#   $total (Number) - the number of pages
pdfjs-thumb-page-title1 =
    .title = Halaman { $page } dari { $total }

# Variables:
#   $page (Number) - the page number
pdfjs-thumb-page-canvas =
    .aria-label = Gambar Mini Halaman { $page }

# Variables:
#   $page (Number) - the page number
pdfjs-thumb-page-checkbox1 =
    .title = Pilih halaman { $page }

## Find panel button title and messages

pdfjs-find-input =
    .title = Cari
    .placeholder = Cari dalam dokumen…
pdfjs-find-previous-button =
    .title = Cari kecocokan frasa sebelumnya
pdfjs-find-previous-button-label = Sebelumnya
pdfjs-find-next-button =
    .title = Cari kecocokan frasa berikutnya
pdfjs-find-next-button-label = Selanjutnya
pdfjs-find-highlight-checkbox = Sorot Semua
pdfjs-find-match-case-checkbox-label = Cocokkan Huruf Besar/Kecil
pdfjs-find-match-diacritics-checkbox-label = Cocokkan Diakritik
pdfjs-find-entire-word-checkbox-label = Seluruh Kata
pdfjs-find-reached-top = Mencapai awal dokumen, dilanjutkan dari akhir
pdfjs-find-reached-bottom = Mencapai akhir dokumen, dilanjutkan dari awal

# Variables:
#   $current (Number) - the index of the currently active find result
#   $total (Number) - the total number of matches in the document
pdfjs-find-match-count =
    { $total ->
        [one] { $current } dari { $total } kecocokan
       *[other] { $current } dari { $total } kecocokan
    }

# Variables:
#   $limit (Number) - the maximum number of matches
pdfjs-find-match-count-limit =
    { $limit ->
        [one] Lebih dari { $limit } kecocokan
       *[other] Lebih dari { $limit } kecocokan
    }

pdfjs-find-not-found = Frasa tidak ditemukan

## Predefined zoom values

pdfjs-page-scale-width = Lebar Halaman
pdfjs-page-scale-fit = Muat Halaman
pdfjs-page-scale-auto = Perbesaran Otomatis
pdfjs-page-scale-actual = Ukuran Sebenarnya

# Variables:
#   $scale (Number) - percent value for page scale
pdfjs-page-scale-percent = { $scale }%

## PDF page

# Variables:
#   $page (Number) - the page number
pdfjs-page-landmark =
    .aria-label = Halaman { $page }

## Loading indicator messages

pdfjs-loading-error = Galat terjadi saat memuat PDF.
pdfjs-invalid-file-error = Berkas PDF tidak valid atau rusak.
pdfjs-missing-file-error = Berkas PDF tidak ada.
pdfjs-unexpected-response-error = Respons peladen tidak diharapkan.
pdfjs-rendering-error = Galat terjadi saat merender halaman.

## Annotations

# Variables:
#   $dateObj (Date) - the modification date and time of the annotation
pdfjs-annotation-date-time-string = { DATETIME($dateObj, dateStyle: "short", timeStyle: "medium") }

# .alt: This is used as a tooltip.
# Variables:
#   $type (String) - an annotation type from a list defined in the PDF spec
# (32000-1:2008 Table 169 – Annotation types).
# Some common types are e.g.: "Check", "Text", "Comment", "Note"
pdfjs-text-annotation-type =
    .alt = [Anotasi { $type }]

## Password

pdfjs-password-label = Masukkan kata sandi untuk membuka berkas PDF ini.
pdfjs-password-invalid = Kata sandi tidak valid. Silakan coba lagi.
pdfjs-password-ok-button = OK
pdfjs-password-cancel-button = Batal
pdfjs-web-fonts-disabled = Fon web dinonaktifkan: tidak dapat menggunakan fon PDF tertanam.

## Editing

pdfjs-editor-free-text-button =
    .title = Teks
pdfjs-editor-color-picker-free-text-input =
    .title = Ubah warna teks
pdfjs-editor-free-text-button-label = Teks
pdfjs-editor-ink-button =
    .title = Gambar
pdfjs-editor-color-picker-ink-input =
    .title = Ubah warna gambar
pdfjs-editor-ink-button-label = Gambar
pdfjs-editor-stamp-button =
    .title = Tambah atau edit gambar
pdfjs-editor-stamp-button-label = Tambah atau edit gambar
pdfjs-editor-highlight-button =
    .title = Sorot
pdfjs-editor-highlight-button-label = Sorot
pdfjs-highlight-floating-button1 =
    .title = Sorot
    .aria-label = Sorot
pdfjs-highlight-floating-button-label = Sorot
pdfjs-comment-floating-button =
    .title = Komentar
    .aria-label = Komentar
pdfjs-comment-floating-button-label = Komentar
pdfjs-editor-comment-button =
    .title = Komentar
    .aria-label = Komentar
pdfjs-editor-comment-button-label = Komentar
pdfjs-editor-signature-button =
    .title = Tambah tanda tangan
pdfjs-editor-signature-button-label = Tambah tanda tangan

## Default editor aria labels

# “Highlight” is a noun, the string is used on the editor for highlights.
pdfjs-editor-highlight-editor =
    .aria-label = Editor sorotan
# “Drawing” is a noun, the string is used on the editor for drawings.
pdfjs-editor-ink-editor =
    .aria-label = Editor gambar

# Used when a signature editor is selected/hovered.
# Variables:
#   $description (String) - a string describing/labeling the signature.
pdfjs-editor-signature-editor1 =
    .aria-description = Editor tanda tangan: { $description }

pdfjs-editor-stamp-editor =
    .aria-label = Editor gambar

## Remove button for the various kind of editor.

pdfjs-editor-remove-ink-button =
    .title = Hapus gambar
pdfjs-editor-remove-freetext-button =
    .title = Hapus teks
pdfjs-editor-remove-stamp-button =
    .title = Hapus gambar
pdfjs-editor-remove-highlight-button =
    .title = Hapus sorotan
pdfjs-editor-remove-signature-button =
    .title = Hapus tanda tangan

##

# Editor Parameters
pdfjs-editor-free-text-color-input = Warna
pdfjs-editor-free-text-size-input = Ukuran
pdfjs-editor-ink-color-input = Warna
pdfjs-editor-ink-thickness-input = Ketebalan
pdfjs-editor-ink-opacity-input = Opasitas
pdfjs-editor-stamp-add-image-button =
    .title = Tambah gambar
pdfjs-editor-stamp-add-image-button-label = Tambah gambar
# This refers to the thickness of the line used for free highlighting (not bound to text)
pdfjs-editor-free-highlight-thickness-input = Ketebalan
pdfjs-editor-free-highlight-thickness-title =
    .title = Ubah ketebalan saat menyorot item selain teks
pdfjs-editor-add-signature-container =
    .aria-label = Kontrol tanda tangan dan tanda tangan tersimpan
pdfjs-editor-signature-add-signature-button =
    .title = Tambah tanda tangan baru
pdfjs-editor-signature-add-signature-button-label = Tambah tanda tangan baru

# Used on the button to use an already saved signature.
# Variables:
#   $description (String) - a string describing/labeling the signature.
pdfjs-editor-add-saved-signature-button =
    .title = Tanda tangan tersimpan: { $description }

# .default-content is used as a placeholder in an empty text editor.
pdfjs-free-text2 =
    .aria-label = Editor Teks
    .default-content = Mulai mengetik…

# Used to show how many comments are present in the pdf file.
# Variables:
#   $count (Number) - the number of comments.
pdfjs-editor-comments-sidebar-title =
    { $count ->
        [one] Komentar
       *[other] Komentar
    }

pdfjs-editor-comments-sidebar-close-button =
    .title = Tutup bilah sisi
    .aria-label = Tutup bilah sisi
pdfjs-editor-comments-sidebar-close-button-label = Tutup bilah sisi

# Instructional copy to add a comment by selecting text or an annotations.
pdfjs-editor-comments-sidebar-no-comments1 = Menemukan sesuatu yang penting? Sorot lalu tinggalkan komentar.
pdfjs-editor-comments-sidebar-no-comments-link = Pelajari lebih lanjut

## Alt-text dialog

# Alternative text (alt text) helps when people can't see the image.
pdfjs-editor-alt-text-button =
    .aria-label = Teks alt
pdfjs-editor-alt-text-button-label = Teks alt

pdfjs-editor-alt-text-edit-button =
    .aria-label = Edit teks alt
pdfjs-editor-alt-text-dialog-label = Pilih opsi
pdfjs-editor-alt-text-dialog-description = Teks alt (teks alternatif) membantu saat orang tidak dapat melihat gambar atau saat gambar gagal dimuat.
pdfjs-editor-alt-text-add-description-label = Tambah deskripsi
pdfjs-editor-alt-text-add-description-description = Buat sekitar 1-2 kalimat yang menjelaskan subjek, latar, atau tindakan.
pdfjs-editor-alt-text-mark-decorative-label = Tandai sebagai dekoratif
pdfjs-editor-alt-text-mark-decorative-description = Ini digunakan untuk gambar hiasan, seperti bingkai atau tanda air.
pdfjs-editor-alt-text-cancel-button = Batal
pdfjs-editor-alt-text-save-button = Simpan
pdfjs-editor-alt-text-decorative-tooltip = Ditandai sebagai dekoratif

# .placeholder: This is a placeholder for the alt text input area
pdfjs-editor-alt-text-textarea =
    .placeholder = Misalnya, “Seorang pemuda duduk di meja untuk menyantap makanan”

## Editor resizers
## This is used in an aria label to help to understand the role of the resizer.

pdfjs-editor-resizer-top-left =
    .aria-label = Sudut kiri atas — ubah ukuran
pdfjs-editor-resizer-top-middle =
    .aria-label = Tengah atas — ubah ukuran
pdfjs-editor-resizer-top-right =
    .aria-label = Sudut kanan atas — ubah ukuran
pdfjs-editor-resizer-middle-right =
    .aria-label = Tengah kanan — ubah ukuran
pdfjs-editor-resizer-bottom-right =
    .aria-label = Sudut kanan bawah — ubah ukuran
pdfjs-editor-resizer-bottom-middle =
    .aria-label = Tengah bawah — ubah ukuran
pdfjs-editor-resizer-bottom-left =
    .aria-label = Sudut kiri bawah — ubah ukuran
pdfjs-editor-resizer-middle-left =
    .aria-label = Tengah kiri — ubah ukuran

## Color picker

# This means "Color used to highlight text"
pdfjs-editor-highlight-colorpicker-label = Warna sorotan

pdfjs-editor-colorpicker-button =
    .title = Ubah warna
pdfjs-editor-colorpicker-dropdown =
    .aria-label = Pilihan warna
pdfjs-editor-colorpicker-yellow =
    .title = Kuning
pdfjs-editor-colorpicker-green =
    .title = Hijau
pdfjs-editor-colorpicker-blue =
    .title = Biru
pdfjs-editor-colorpicker-pink =
    .title = Merah muda
pdfjs-editor-colorpicker-red =
    .title = Merah

## Show all highlights
## This is a toggle button to show/hide all the highlights.

pdfjs-editor-highlight-show-all-button-label = Tampilkan semua
pdfjs-editor-highlight-show-all-button =
    .title = Tampilkan semua

## New alt-text dialog
## Group note for entire feature: Alternative text (alt text) helps when people can't see the image. This feature includes a tool to create alt text automatically using an AI model that works locally on the user's device to preserve privacy.

# Modal header positioned above a text box where users can edit the alt text.
pdfjs-editor-new-alt-text-dialog-edit-label = Edit teks alt (deskripsi gambar)

# Modal header positioned above a text box where users can add the alt text.
pdfjs-editor-new-alt-text-dialog-add-label = Tambah teks alt (deskripsi gambar)

pdfjs-editor-new-alt-text-textarea =
    .placeholder = Tulis deskripsi Anda di sini…

# This text refers to the alt text box above this description. It offers a definition of alt text.
pdfjs-editor-new-alt-text-description = Deskripsi singkat bagi orang yang tidak dapat melihat gambar atau saat gambar gagal dimuat.

# This is a required legal disclaimer that refers to the automatically created text inside the alt text box above this text. It disappears if the text is edited by a human.
pdfjs-editor-new-alt-text-disclaimer1 = Teks alt ini dibuat secara otomatis dan mungkin tidak akurat.
pdfjs-editor-new-alt-text-disclaimer-learn-more-url = Pelajari lebih lanjut

pdfjs-editor-new-alt-text-create-automatically-button-label = Buat teks alt secara otomatis
pdfjs-editor-new-alt-text-not-now-button = Jangan sekarang
pdfjs-editor-new-alt-text-error-title = Tidak dapat membuat teks alt secara otomatis
pdfjs-editor-new-alt-text-error-description = Silakan tulis teks alt Anda sendiri atau coba lagi nanti.
pdfjs-editor-new-alt-text-error-close-button = Tutup

# Variables:
#   $totalSize (Number) - the total size (in MB) of the AI model.
#   $downloadedSize (Number) - the downloaded size (in MB) of the AI model.
pdfjs-editor-new-alt-text-ai-model-downloading-progress = Mengunduh model AI teks alt ({ $downloadedSize } dari { $totalSize } MB)
    .aria-valuetext = Mengunduh model AI teks alt ({ $downloadedSize } dari { $totalSize } MB)

# This is a button that users can click to edit the alt text they have already added.
pdfjs-editor-new-alt-text-added-button =
    .aria-label = Teks alt ditambahkan
pdfjs-editor-new-alt-text-added-button-label = Teks alt ditambahkan

# This is a button that users can click to open the alt text editor and add alt text when it is not present.
pdfjs-editor-new-alt-text-missing-button =
    .aria-label = Teks alt tidak ada
pdfjs-editor-new-alt-text-missing-button-label = Teks alt tidak ada

# This is a button that opens up the alt text modal where users should review the alt text that was automatically generated.
pdfjs-editor-new-alt-text-to-review-button =
    .aria-label = Tinjau teks alt
pdfjs-editor-new-alt-text-to-review-button-label = Tinjau teks alt

# "Created automatically" is a prefix that will be added to the beginning of any alt text that has been automatically generated. After the colon, the user will see/hear the actual alt text description. If the alt text has been edited by a human, this prefix will not appear.
# Variables:
#   $generatedAltText (String) - the generated alt-text.
pdfjs-editor-new-alt-text-generated-alt-text-with-disclaimer = Dibuat secara otomatis: { $generatedAltText }

## Image alt-text settings

pdfjs-image-alt-text-settings-button =
    .title = Pengaturan teks alt gambar
pdfjs-image-alt-text-settings-button-label = Pengaturan teks alt gambar

pdfjs-editor-alt-text-settings-dialog-label = Pengaturan teks alt gambar
pdfjs-editor-alt-text-settings-automatic-title = Teks alt otomatis
pdfjs-editor-alt-text-settings-create-model-button-label = Buat teks alt secara otomatis
pdfjs-editor-alt-text-settings-create-model-description = Menyarankan deskripsi untuk membantu orang yang tidak dapat melihat gambar atau saat gambar gagal dimuat.

pdfjs-editor-alt-text-settings-editor-title = Editor teks alt
pdfjs-editor-alt-text-settings-show-dialog-button-label = Tampilkan editor teks alt segera saat menambahkan gambar
pdfjs-editor-alt-text-settings-show-dialog-description = Membantu Anda memastikan semua gambar memiliki teks alt.
pdfjs-editor-alt-text-settings-close-button = Tutup

## Accessibility labels (announced by screen readers) for objects added to the editor.

pdfjs-editor-highlight-added-alert = Sorotan ditambahkan
pdfjs-editor-freetext-added-alert = Teks ditambahkan
pdfjs-editor-ink-added-alert = Gambar ditambahkan
pdfjs-editor-stamp-added-alert = Gambar ditambahkan
pdfjs-editor-signature-added-alert = Tanda tangan ditambahkan

## "Annotations removed" bar

pdfjs-editor-undo-bar-message-highlight = Sorotan dihapus
pdfjs-editor-undo-bar-message-freetext = Teks dihapus
pdfjs-editor-undo-bar-message-ink = Gambar dihapus
pdfjs-editor-undo-bar-message-stamp = Gambar dihapus
pdfjs-editor-undo-bar-message-signature = Tanda tangan dihapus
pdfjs-editor-undo-bar-message-comment = Komentar dihapus
# Variables:
#   $count (Number) - the number of removed annotations.
pdfjs-editor-undo-bar-message-multiple =
    { $count ->
        [one] { $count } anotasi dihapus
       *[other] { $count } anotasi dihapus
    }

pdfjs-editor-undo-bar-undo-button =
    .title = Urungkan
pdfjs-editor-undo-bar-undo-button-label = Urungkan
pdfjs-editor-undo-bar-close-button =
    .title = Tutup
pdfjs-editor-undo-bar-close-button-label = Tutup

## Add a signature dialog

pdfjs-editor-add-signature-dialog-label = Modal ini memungkinkan pengguna membuat tanda tangan untuk ditambahkan ke dokumen PDF. Pengguna dapat mengedit nama (yang juga berfungsi sebagai teks alt), dan secara opsional menyimpan tanda tangan untuk penggunaan berulang.
pdfjs-editor-add-signature-dialog-title = Tambah tanda tangan

## Tab names

# Type is a verb (you can type your name as signature)
pdfjs-editor-add-signature-type-button = Ketik
    .title = Ketik
# Draw is a verb (you can draw your signature)
pdfjs-editor-add-signature-draw-button = Gambar
    .title = Gambar
pdfjs-editor-add-signature-image-button = Gambar
    .title = Gambar

## Tab panels

pdfjs-editor-add-signature-type-input =
    .aria-label = Ketik tanda tangan Anda
    .placeholder = Ketik tanda tangan Anda
pdfjs-editor-add-signature-draw-placeholder = Gambar tanda tangan Anda
pdfjs-editor-add-signature-draw-thickness-range-label = Ketebalan

# Variables:
#   $thickness (Number) - the thickness (in pixels) of the line used to draw a signature.
pdfjs-editor-add-signature-draw-thickness-range =
    .title = Ketebalan gambar: { $thickness }

pdfjs-editor-add-signature-image-placeholder = Seret berkas ke sini untuk mengunggah
pdfjs-editor-add-signature-image-browse-link =
    { PLATFORM() ->
        [macos] Atau pilih berkas gambar
       *[other] Atau telusuri berkas gambar
    }

## Controls

pdfjs-editor-add-signature-description-label = Deskripsi (teks alt)
pdfjs-editor-add-signature-description-input =
    .title = Deskripsi (teks alt)
pdfjs-editor-add-signature-description-default-when-drawing = Tanda tangan


pdfjs-editor-add-signature-clear-button-label = Bersihkan tanda tangan
pdfjs-editor-add-signature-clear-button =
    .title = Bersihkan tanda tangan
pdfjs-editor-add-signature-save-checkbox = Simpan tanda tangan
pdfjs-editor-add-signature-save-warning-message = Anda telah mencapai batas 5 tanda tangan tersimpan. Hapus salah satu untuk menyimpan lebih banyak.
pdfjs-editor-add-signature-image-upload-error-title = Tidak dapat mengunggah gambar
pdfjs-editor-add-signature-image-upload-error-description = Periksa sambungan jaringan Anda atau coba gambar lain.
pdfjs-editor-add-signature-image-no-data-error-title = Tidak dapat mengonversi gambar ini menjadi tanda tangan
pdfjs-editor-add-signature-image-no-data-error-description = Silakan coba mengunggah gambar lain.
pdfjs-editor-add-signature-error-close-button = Tutup

## Dialog buttons

pdfjs-editor-add-signature-cancel-button = Batal
pdfjs-editor-add-signature-add-button = Tambah

## Main menu for adding/removing signatures

pdfjs-editor-delete-signature-button1 =
    .title = Hapus tanda tangan tersimpan
pdfjs-editor-delete-signature-button-label1 = Hapus tanda tangan tersimpan

## Editor toolbar

pdfjs-editor-add-signature-edit-button-label = Edit deskripsi

## Edit signature description dialog

pdfjs-editor-edit-signature-dialog-title = Edit deskripsi

## Dialog buttons

pdfjs-editor-edit-signature-update-button = Perbarui

## Comment popup

pdfjs-show-comment-button =
    .title = Tampilkan komentar

pdfjs-editor-edit-comment-popup-button-label = Edit komentar
pdfjs-editor-edit-comment-popup-button =
    .title = Edit komentar
pdfjs-editor-delete-comment-popup-button-label = Hapus komentar
pdfjs-editor-delete-comment-popup-button =
    .title = Hapus komentar

##  Edit a comment dialog

# An existing comment is edited
pdfjs-editor-edit-comment-dialog-title-when-editing = Edit komentar
pdfjs-editor-edit-comment-dialog-save-button-when-editing = Perbarui

# No existing comment
pdfjs-editor-edit-comment-dialog-title-when-adding = Tambah komentar
pdfjs-editor-edit-comment-dialog-save-button-when-adding = Tambah

pdfjs-editor-edit-comment-dialog-text-input =
    .placeholder = Mulai mengetik…

pdfjs-editor-edit-comment-dialog-cancel-button = Batal

## Edit a comment button in the editor toolbar

pdfjs-editor-add-comment-button =
    .title = Tambah komentar

## The view manager is a sidebar displaying different views:
##  - thumbnails;
##  - outline;
##  - attachments;
##  - layers.
## The thumbnails view is used to edit the pdf: remove/insert pages, ...

pdfjs-toggle-views-manager-button1 =
    .title = Kelola halaman
pdfjs-toggle-views-manager-notification-button =
    .title = Alihkan Bilah Sisi (dokumen berisi gambar mini/kerangka/lampiran/lapisan)
pdfjs-toggle-views-manager-button1-label = Kelola halaman

pdfjs-views-manager-sidebar =
    .aria-label = Bilah sisi
pdfjs-views-manager-sidebar-resizer =
    .aria-label = Pengubah ukuran bilah sisi
pdfjs-views-manager-view-selector-button =
    .title = Tampilan
pdfjs-views-manager-view-selector-button-label = Tampilan
pdfjs-views-manager-pages-title = Halaman
pdfjs-views-manager-outlines-title1 = Kerangka dokumen
    .title = Kerangka dokumen (klik ganda untuk membentangkan/menciutkan semua item)
pdfjs-views-manager-attachments-title = Lampiran
pdfjs-views-manager-layers-title1 = Lapisan
    .title = Lapisan (klik ganda untuk mengatur ulang semua lapisan ke keadaan baku)

pdfjs-views-manager-pages-option-label = Halaman
pdfjs-views-manager-outlines-option-label = Kerangka dokumen
pdfjs-views-manager-attachments-option-label = Lampiran
pdfjs-views-manager-layers-option-label = Lapisan

pdfjs-views-manager-add-file-button =
    .title = Tambah berkas
pdfjs-views-manager-add-file-button-label = Tambah berkas

# Variables:
#   $count (Number) - the number of selected pages.
pdfjs-views-manager-pages-status-action-label =
    { $count ->
        [one] { $count } dipilih
        *[other] { $count } dipilih
    }
pdfjs-views-manager-pages-status-none-action-label = Pilih halaman
pdfjs-views-manager-pages-status-action-button-label = Kelola
pdfjs-views-manager-pages-status-copy-button-label = Salin
pdfjs-views-manager-pages-status-cut-button-label = Potong
pdfjs-views-manager-pages-status-delete-button-label = Hapus
pdfjs-views-manager-pages-status-export-selected-button-label = Ekspor yang dipilih…

# Variables:
#   $count (Number) - the number of selected pages to be cut.
pdfjs-views-manager-status-undo-cut-label =
    { $count ->
        [one] 1 halaman dipotong
        *[other] { $count } halaman dipotong
    }

# Variables:
#   $count (Number) - the number of selected pages to be copied.
pdfjs-views-manager-pages-status-undo-copy-label =
    { $count ->
        [one] 1 halaman disalin
        *[other] { $count } halaman disalin
    }

# Variables:
#   $count (Number) - the number of selected pages to be deleted.
pdfjs-views-manager-pages-status-undo-delete-label =
    { $count ->
        [one] 1 halaman dihapus
        *[other] { $count } halaman dihapus
    }

pdfjs-views-manager-status-undo-button-label = Urungkan
pdfjs-views-manager-status-done-button-label = Selesai
pdfjs-views-manager-status-close-button =
    .title = Tutup
pdfjs-views-manager-status-close-button-label = Tutup

pdfjs-views-manager-paste-button-label = Tempel
pdfjs-views-manager-paste-button-before =
    .title = Tempel sebelum halaman pertama

# Variables:
#   $page (Number) - the page number after which the paste button is.
pdfjs-views-manager-paste-button-after =
    .title = Tempel setelah halaman { $page }

# Badge used to promote a new feature in the UI, keep it as short as possible.
# It's spelled uppercase for English, but it can be translated as usual.
pdfjs-new-badge-content = BARU

pdfjs-views-manager-waiting-for-file = Mengunggah berkas…

## Digital signature properties (signature verification panel)

pdfjs-digital-signature-properties-button =
    .title = Properti tanda tangan digital
    .aria-label = Properti tanda tangan digital
pdfjs-digital-signature-properties-button-label = Properti tanda tangan digital

## Banner shown above the signature list summarising the overall
## verification state of the document. Each variant is selected by the
## viewer based on the worst per-signature status; one signature is
## enough to lower the banner.
##
## Variables:
##   $count (Number) - number of signatures at the worst level.

pdfjs-digital-signature-properties-banner-verified = Dokumen ditandatangani dengan tanda tangan digital yang sah
pdfjs-digital-signature-properties-banner-unknown =
    { $count ->
        [one] Dokumen ditandatangani tetapi { $count } tanda tangan digital tidak dapat diverifikasi
       *[other] Dokumen ditandatangani tetapi { $count } tanda tangan digital tidak dapat diverifikasi
    }
pdfjs-digital-signature-properties-banner-untrusted =
    { $count ->
        [one] Dokumen ditandatangani dengan { $count } sertifikat yang tidak dipercaya
       *[other] Dokumen ditandatangani dengan { $count } sertifikat yang tidak dipercaya
    }
pdfjs-digital-signature-properties-banner-expired =
    { $count ->
        [one] Dokumen ditandatangani dengan { $count } sertifikat kedaluwarsa
       *[other] Dokumen ditandatangani dengan { $count } sertifikat kedaluwarsa
    }
pdfjs-digital-signature-properties-banner-invalid =
    { $count ->
        [one] Dokumen memiliki { $count } tanda tangan digital yang tidak sah
       *[other] Dokumen memiliki { $count } tanda tangan digital yang tidak sah
    }
pdfjs-digital-signature-properties-banner-revoked =
    { $count ->
        [one] Dokumen ditandatangani dengan { $count } sertifikat yang dicabut
       *[other] Dokumen ditandatangani dengan { $count } sertifikat yang dicabut
    }

## Per-signature status row. Only three distinct strings are needed:
## the signature crypto either verified (the cert chain may still be
## untrusted/expired/revoked, but that's surfaced on the cert row
## below), or it failed, or its sub-format isn't supported.

pdfjs-digital-signature-properties-status-verified = Status: Tanda tangan terverifikasi
pdfjs-digital-signature-properties-status-invalid = Status: Tanda tangan tidak sah
pdfjs-digital-signature-properties-status-unknown = Status: Tidak dapat memverifikasi (tidak didukung)

## Per-signature certificate row. The variants with an issuer / date in
## parentheses embed fully-localized context — no English fall-through.
##
## Variables:
##   $issuer (String) - issuer or subject common name from the cert.
##   $dateObj (Date)  - notAfter date for the expired-with-date form.

pdfjs-digital-signature-properties-certificate-trusted = Sertifikat: Dipercaya ({ $issuer })
pdfjs-digital-signature-properties-certificate-unknown = Sertifikat: Tidak tersedia
pdfjs-digital-signature-properties-certificate-untrusted = Sertifikat: Tidak dipercaya
pdfjs-digital-signature-properties-certificate-untrusted-unknown-issuer = Sertifikat: Penerbit tidak dikenal ({ $issuer })
pdfjs-digital-signature-properties-certificate-untrusted-self-signed = Sertifikat: Ditandatangani sendiri ({ $issuer })
pdfjs-digital-signature-properties-certificate-untrusted-untrusted-issuer = Sertifikat: Penerbit tidak dipercaya ({ $issuer })
pdfjs-digital-signature-properties-certificate-expired = Sertifikat: Kedaluwarsa
pdfjs-digital-signature-properties-certificate-expired-with-date = Sertifikat: Kedaluwarsa ({ DATETIME($dateObj, dateStyle: "medium") })
pdfjs-digital-signature-properties-certificate-revoked = Sertifikat: Dicabut

##

pdfjs-digital-signature-properties-view-certificate = Lihat sertifikat

# Shown beneath an invalid signature card to explain why verification
# failed. The text comes from NSS (e.g. "Signature integrity has been
# compromised", "PKCS#7 signature could not be parsed") and is not
# itself localized — it is the underlying error message produced by
# the verification backend.
# Variables:
#   $reason (String) - error message describing why the signature
#                      could not be verified.
pdfjs-digital-signature-properties-reason = Alasan: { $reason }
# Variables:
#   $dateObj (Date) - the signing time from the /Sig dict's /M entry.
pdfjs-digital-signature-properties-timestamp = Stempel waktu: { DATETIME($dateObj, dateStyle: "short", timeStyle: "medium") }
# Variables:
#   $count (Number) - number of nested sub-signatures (one per earlier
#                     incremental revision of the document).
pdfjs-digital-signature-properties-sub-signatures =
    { $count ->
        [one] Sub-tanda tangan ({ $count })
       *[other] Sub-tanda tangan ({ $count })
    }
