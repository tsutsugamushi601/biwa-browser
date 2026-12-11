# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at http://mozilla.org/MPL/2.0/.

## Main toolbar buttons (tooltips and alt text for images)

pdfjs-previous-button =
    .title = 上一頁
pdfjs-previous-button-label = 上一頁
pdfjs-next-button =
    .title = 下一頁
pdfjs-next-button-label = 下一頁

# .title: Tooltip for the pageNumber input.
pdfjs-page-input =
    .title = 頁面

# Variables:
#   $pagesCount (Number) - the total number of pages in the document
# This string follows an input field with the number of the page currently displayed.
pdfjs-of-pages = / { $pagesCount }

# Variables:
#   $pageNumber (Number) - the currently visible page
#   $pagesCount (Number) - the total number of pages in the document
pdfjs-page-of-pages = ({ $pageNumber } / { $pagesCount })

pdfjs-zoom-out-button =
    .title = 縮小
pdfjs-zoom-out-button-label = 縮小
pdfjs-zoom-in-button =
    .title = 放大
pdfjs-zoom-in-button-label = 放大
pdfjs-zoom-select =
    .title = 縮放
pdfjs-presentation-mode-button =
    .title = 切換至簡報模式
pdfjs-presentation-mode-button-label = 簡報模式
pdfjs-open-file-button =
    .title = 開啟檔案
pdfjs-open-file-button-label = 開啟
pdfjs-print-button =
    .title = 列印
pdfjs-print-button-label = 列印
pdfjs-save-button =
    .title = 儲存
pdfjs-save-button-label = 儲存

# Used in Firefox for Android as a tooltip for the download button (“download” is a verb).
pdfjs-download-button =
    .title = 下載

# Used in Firefox for Android as a label for the download button (“download” is a verb).
# Length of the translation matters since we are in a mobile context, with limited screen estate.
pdfjs-download-button-label = 下載

pdfjs-bookmark-button =
    .title = 目前頁面（檢視目前頁面的網址）
pdfjs-bookmark-button-label = 目前頁面

##  Secondary toolbar and context menu

pdfjs-tools-button =
    .title = 工具

pdfjs-tools-button-label = 工具
pdfjs-first-page-button =
    .title = 跳至第一頁
pdfjs-first-page-button-label = 跳至第一頁
pdfjs-last-page-button =
    .title = 跳至最後一頁
pdfjs-last-page-button-label = 跳至最後一頁
pdfjs-page-rotate-cw-button =
    .title = 順時針旋轉
pdfjs-page-rotate-cw-button-label = 順時針旋轉
pdfjs-page-rotate-ccw-button =
    .title = 逆時針旋轉
pdfjs-page-rotate-ccw-button-label = 逆時針旋轉
pdfjs-cursor-text-select-tool-button =
    .title = 啟用文字選取工具
pdfjs-cursor-text-select-tool-button-label = 文字選取工具
pdfjs-cursor-hand-tool-button =
    .title = 啟用手形工具
pdfjs-cursor-hand-tool-button-label = 手形工具
pdfjs-scroll-page-button =
    .title = 使用單頁捲動
pdfjs-scroll-page-button-label = 單頁捲動
pdfjs-scroll-vertical-button =
    .title = 使用垂直捲動
pdfjs-scroll-vertical-button-label = 垂直捲動
pdfjs-scroll-horizontal-button =
    .title = 使用水平捲動
pdfjs-scroll-horizontal-button-label = 水平捲動
pdfjs-scroll-wrapped-button =
    .title = 使用並排捲動
pdfjs-scroll-wrapped-button-label = 並排捲動
pdfjs-spread-none-button =
    .title = 不要合併跨頁
pdfjs-spread-none-button-label = 不跨頁
pdfjs-spread-odd-button =
    .title = 從奇數頁開始合併跨頁
pdfjs-spread-odd-button-label = 奇數頁跨頁
pdfjs-spread-even-button =
    .title = 從偶數頁開始合併跨頁
pdfjs-spread-even-button-label = 偶數頁跨頁

## Document properties dialog

pdfjs-document-properties-button =
    .title = 文件內容…
pdfjs-document-properties-button-label = 文件內容…
pdfjs-document-properties-file-name = 檔案名稱：
pdfjs-document-properties-file-size = 檔案大小：

# Variables:
#   $kb (Number) - the PDF file size in kilobytes
#   $b (Number) - the PDF file size in bytes
pdfjs-document-properties-size-kb = { NUMBER($kb, maximumSignificantDigits: 3) } KB（{ $b } 位元組）

# Variables:
#   $mb (Number) - the PDF file size in megabytes
#   $b (Number) - the PDF file size in bytes
pdfjs-document-properties-size-mb = { NUMBER($mb, maximumSignificantDigits: 3) } MB（{ $b } 位元組）

pdfjs-document-properties-title = 標題：
pdfjs-document-properties-author = 作者：
pdfjs-document-properties-subject = 主題：
pdfjs-document-properties-keywords = 關鍵字：
pdfjs-document-properties-creation-date = 建立日期：
pdfjs-document-properties-modification-date = 修改日期：

# Variables:
#   $dateObj (Date) - the creation/modification date and time of the PDF file
pdfjs-document-properties-date-time-string = { DATETIME($dateObj, dateStyle: "short", timeStyle: "medium") }

pdfjs-document-properties-creator = 建立者：
pdfjs-document-properties-producer = PDF 製作程式：
pdfjs-document-properties-version = PDF 版本：
pdfjs-document-properties-page-count = 頁數：
pdfjs-document-properties-page-size = 頁面大小：
pdfjs-document-properties-page-size-unit-inches = 英吋
pdfjs-document-properties-page-size-unit-millimeters = 公釐
pdfjs-document-properties-page-size-orientation-portrait = 直向
pdfjs-document-properties-page-size-orientation-landscape = 橫向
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

pdfjs-document-properties-page-size-dimension-string = { $width } × { $height } { $unit }（{ $orientation }）
pdfjs-document-properties-page-size-dimension-name-string = { $width } × { $height } { $unit }（{ $name }，{ $orientation }）

##

# The linearization status of the document; usually called "Fast Web View" in
# English locales of Adobe software.
pdfjs-document-properties-linearized = 快速網頁檢視：
pdfjs-document-properties-linearized-yes = 是
pdfjs-document-properties-linearized-no = 否
pdfjs-document-properties-close-button = 關閉

## Print

pdfjs-print-progress-message = 正在準備列印文件…

# Variables:
#   $progress (Number) - percent value
pdfjs-print-progress-percent = { $progress }%

pdfjs-print-progress-close-button = 取消
pdfjs-printing-not-supported = 警告：此瀏覽器尚未完整支援列印功能。
pdfjs-printing-not-ready = 警告：此 PDF 尚未載入完成，無法列印。

## Tooltips and alt text for side panel toolbar buttons

pdfjs-current-outline-item-button =
    .title = 尋找目前大綱項目
pdfjs-current-outline-item-button-label = 目前大綱項目
pdfjs-findbar-button =
    .title = 在文件中尋找
pdfjs-findbar-button-label = 尋找
pdfjs-additional-layers = 其他圖層

## Thumbnails panel item (tooltip and alt text for images)

# Variables:
#   $page (Number) - the page number
#   $total (Number) - the number of pages
pdfjs-thumb-page-title1 =
    .title = 第 { $page } 頁，共 { $total } 頁

# Variables:
#   $page (Number) - the page number
pdfjs-thumb-page-canvas =
    .aria-label = 第 { $page } 頁的縮圖

# Variables:
#   $page (Number) - the page number
pdfjs-thumb-page-checkbox1 =
    .title = 選取第 { $page } 頁

## Find panel button title and messages

pdfjs-find-input =
    .title = 尋找
    .placeholder = 在文件中尋找…
pdfjs-find-previous-button =
    .title = 尋找上一個符合的項目
pdfjs-find-previous-button-label = 上一個
pdfjs-find-next-button =
    .title = 尋找下一個符合的項目
pdfjs-find-next-button-label = 下一個
pdfjs-find-highlight-checkbox = 全部強調顯示
pdfjs-find-match-case-checkbox-label = 區分大小寫
pdfjs-find-match-diacritics-checkbox-label = 符合變音符號
pdfjs-find-entire-word-checkbox-label = 完整字詞
pdfjs-find-reached-top = 已捲動至文件頂端，從底端繼續尋找
pdfjs-find-reached-bottom = 已捲動至文件底端，從頂端繼續尋找

# Variables:
#   $current (Number) - the index of the currently active find result
#   $total (Number) - the total number of matches in the document
pdfjs-find-match-count =
    { $total ->
        [one] 第 { $current } 筆，共 { $total } 筆符合
       *[other] 第 { $current } 筆，共 { $total } 筆符合
    }

# Variables:
#   $limit (Number) - the maximum number of matches
pdfjs-find-match-count-limit =
    { $limit ->
        [one] 超過 { $limit } 筆符合
       *[other] 超過 { $limit } 筆符合
    }

pdfjs-find-not-found = 找不到指定的詞組

## Predefined zoom values

pdfjs-page-scale-width = 頁面寬度
pdfjs-page-scale-fit = 適合頁面
pdfjs-page-scale-auto = 自動縮放
pdfjs-page-scale-actual = 實際大小

# Variables:
#   $scale (Number) - percent value for page scale
pdfjs-page-scale-percent = { $scale }%

## PDF page

# Variables:
#   $page (Number) - the page number
pdfjs-page-landmark =
    .aria-label = 第 { $page } 頁

## Loading indicator messages

pdfjs-loading-error = 載入 PDF 時發生錯誤。
pdfjs-invalid-file-error = 無效或已毀損的 PDF 檔案。
pdfjs-missing-file-error = 找不到 PDF 檔案。
pdfjs-unexpected-response-error = 未預期的伺服器回應。
pdfjs-rendering-error = 繪製頁面時發生錯誤。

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
    .alt = [{ $type } 註解]

## Password

pdfjs-password-label = 請輸入密碼以開啟此 PDF 檔案。
pdfjs-password-invalid = 密碼無效，請再試一次。
pdfjs-password-ok-button = 確定
pdfjs-password-cancel-button = 取消
pdfjs-web-fonts-disabled = 已停用網頁字型：無法使用內嵌的 PDF 字型。

## Editing

pdfjs-editor-free-text-button =
    .title = 文字
pdfjs-editor-color-picker-free-text-input =
    .title = 變更文字色彩
pdfjs-editor-free-text-button-label = 文字
pdfjs-editor-ink-button =
    .title = 繪圖
pdfjs-editor-color-picker-ink-input =
    .title = 變更繪圖色彩
pdfjs-editor-ink-button-label = 繪圖
pdfjs-editor-stamp-button =
    .title = 新增或編輯圖片
pdfjs-editor-stamp-button-label = 新增或編輯圖片
pdfjs-editor-highlight-button =
    .title = 醒目提示
pdfjs-editor-highlight-button-label = 醒目提示
pdfjs-highlight-floating-button1 =
    .title = 醒目提示
    .aria-label = 醒目提示
pdfjs-highlight-floating-button-label = 醒目提示
pdfjs-comment-floating-button =
    .title = 註解
    .aria-label = 註解
pdfjs-comment-floating-button-label = 註解
pdfjs-editor-comment-button =
    .title = 註解
    .aria-label = 註解
pdfjs-editor-comment-button-label = 註解
pdfjs-editor-signature-button =
    .title = 新增簽名
pdfjs-editor-signature-button-label = 新增簽名

## Default editor aria labels

# “Highlight” is a noun, the string is used on the editor for highlights.
pdfjs-editor-highlight-editor =
    .aria-label = 醒目提示編輯器
# “Drawing” is a noun, the string is used on the editor for drawings.
pdfjs-editor-ink-editor =
    .aria-label = 繪圖編輯器

# Used when a signature editor is selected/hovered.
# Variables:
#   $description (String) - a string describing/labeling the signature.
pdfjs-editor-signature-editor1 =
    .aria-description = 簽名編輯器：{ $description }

pdfjs-editor-stamp-editor =
    .aria-label = 圖片編輯器

## Remove button for the various kind of editor.

pdfjs-editor-remove-ink-button =
    .title = 移除繪圖
pdfjs-editor-remove-freetext-button =
    .title = 移除文字
pdfjs-editor-remove-stamp-button =
    .title = 移除圖片
pdfjs-editor-remove-highlight-button =
    .title = 移除醒目提示
pdfjs-editor-remove-signature-button =
    .title = 移除簽名

##

# Editor Parameters
pdfjs-editor-free-text-color-input = 色彩
pdfjs-editor-free-text-size-input = 大小
pdfjs-editor-ink-color-input = 色彩
pdfjs-editor-ink-thickness-input = 粗細
pdfjs-editor-ink-opacity-input = 不透明度
pdfjs-editor-stamp-add-image-button =
    .title = 新增圖片
pdfjs-editor-stamp-add-image-button-label = 新增圖片
# This refers to the thickness of the line used for free highlighting (not bound to text)
pdfjs-editor-free-highlight-thickness-input = 粗細
pdfjs-editor-free-highlight-thickness-title =
    .title = 變更醒目提示非文字項目時的粗細
pdfjs-editor-add-signature-container =
    .aria-label = 簽名控制項與已儲存的簽名
pdfjs-editor-signature-add-signature-button =
    .title = 新增簽名
pdfjs-editor-signature-add-signature-button-label = 新增簽名

# Used on the button to use an already saved signature.
# Variables:
#   $description (String) - a string describing/labeling the signature.
pdfjs-editor-add-saved-signature-button =
    .title = 已儲存的簽名：{ $description }

# .default-content is used as a placeholder in an empty text editor.
pdfjs-free-text2 =
    .aria-label = 文字編輯器
    .default-content = 開始輸入…

# Used to show how many comments are present in the pdf file.
# Variables:
#   $count (Number) - the number of comments.
pdfjs-editor-comments-sidebar-title =
    { $count ->
        [one] 註解
       *[other] 註解
    }

pdfjs-editor-comments-sidebar-close-button =
    .title = 關閉側邊欄
    .aria-label = 關閉側邊欄
pdfjs-editor-comments-sidebar-close-button-label = 關閉側邊欄

# Instructional copy to add a comment by selecting text or an annotations.
pdfjs-editor-comments-sidebar-no-comments1 = 看到值得注意的內容嗎？醒目提示並留下註解吧。
pdfjs-editor-comments-sidebar-no-comments-link = 了解更多

## Alt-text dialog

# Alternative text (alt text) helps when people can't see the image.
pdfjs-editor-alt-text-button =
    .aria-label = 替代文字
pdfjs-editor-alt-text-button-label = 替代文字

pdfjs-editor-alt-text-edit-button =
    .aria-label = 編輯替代文字
pdfjs-editor-alt-text-dialog-label = 選擇一個選項
pdfjs-editor-alt-text-dialog-description = 替代文字可在人們看不到圖片或圖片無法載入時提供說明。
pdfjs-editor-alt-text-add-description-label = 新增說明
pdfjs-editor-alt-text-add-description-description = 請盡量用 1 到 2 句話描述主題、場景或動作。
pdfjs-editor-alt-text-mark-decorative-label = 標記為裝飾性圖片
pdfjs-editor-alt-text-mark-decorative-description = 適用於邊框或浮水印等裝飾性圖片。
pdfjs-editor-alt-text-cancel-button = 取消
pdfjs-editor-alt-text-save-button = 儲存
pdfjs-editor-alt-text-decorative-tooltip = 已標記為裝飾性圖片

# .placeholder: This is a placeholder for the alt text input area
pdfjs-editor-alt-text-textarea =
    .placeholder = 例如：「一名年輕男子坐在餐桌前準備用餐」

## Editor resizers
## This is used in an aria label to help to understand the role of the resizer.

pdfjs-editor-resizer-top-left =
    .aria-label = 左上角 — 調整大小
pdfjs-editor-resizer-top-middle =
    .aria-label = 頂端中央 — 調整大小
pdfjs-editor-resizer-top-right =
    .aria-label = 右上角 — 調整大小
pdfjs-editor-resizer-middle-right =
    .aria-label = 右側中央 — 調整大小
pdfjs-editor-resizer-bottom-right =
    .aria-label = 右下角 — 調整大小
pdfjs-editor-resizer-bottom-middle =
    .aria-label = 底端中央 — 調整大小
pdfjs-editor-resizer-bottom-left =
    .aria-label = 左下角 — 調整大小
pdfjs-editor-resizer-middle-left =
    .aria-label = 左側中央 — 調整大小

## Color picker

# This means "Color used to highlight text"
pdfjs-editor-highlight-colorpicker-label = 醒目提示色彩

pdfjs-editor-colorpicker-button =
    .title = 變更色彩
pdfjs-editor-colorpicker-dropdown =
    .aria-label = 色彩選擇
pdfjs-editor-colorpicker-yellow =
    .title = 黃色
pdfjs-editor-colorpicker-green =
    .title = 綠色
pdfjs-editor-colorpicker-blue =
    .title = 藍色
pdfjs-editor-colorpicker-pink =
    .title = 粉紅色
pdfjs-editor-colorpicker-red =
    .title = 紅色

## Show all highlights
## This is a toggle button to show/hide all the highlights.

pdfjs-editor-highlight-show-all-button-label = 全部顯示
pdfjs-editor-highlight-show-all-button =
    .title = 全部顯示

## New alt-text dialog
## Group note for entire feature: Alternative text (alt text) helps when people can't see the image. This feature includes a tool to create alt text automatically using an AI model that works locally on the user's device to preserve privacy.

# Modal header positioned above a text box where users can edit the alt text.
pdfjs-editor-new-alt-text-dialog-edit-label = 編輯替代文字（圖片說明）

# Modal header positioned above a text box where users can add the alt text.
pdfjs-editor-new-alt-text-dialog-add-label = 新增替代文字（圖片說明）

pdfjs-editor-new-alt-text-textarea =
    .placeholder = 請在此輸入說明…

# This text refers to the alt text box above this description. It offers a definition of alt text.
pdfjs-editor-new-alt-text-description = 給看不到圖片或圖片無法載入的使用者閱讀的簡短說明。

# This is a required legal disclaimer that refers to the automatically created text inside the alt text box above this text. It disappears if the text is edited by a human.
pdfjs-editor-new-alt-text-disclaimer1 = 此替代文字為自動產生，可能不夠準確。
pdfjs-editor-new-alt-text-disclaimer-learn-more-url = 了解更多

pdfjs-editor-new-alt-text-create-automatically-button-label = 自動建立替代文字
pdfjs-editor-new-alt-text-not-now-button = 暫時不要
pdfjs-editor-new-alt-text-error-title = 無法自動建立替代文字
pdfjs-editor-new-alt-text-error-description = 請自行撰寫替代文字，或稍後再試。
pdfjs-editor-new-alt-text-error-close-button = 關閉

# Variables:
#   $totalSize (Number) - the total size (in MB) of the AI model.
#   $downloadedSize (Number) - the downloaded size (in MB) of the AI model.
pdfjs-editor-new-alt-text-ai-model-downloading-progress = 正在下載替代文字 AI 模型（{ $downloadedSize } / { $totalSize } MB）
    .aria-valuetext = 正在下載替代文字 AI 模型（{ $downloadedSize } / { $totalSize } MB）

# This is a button that users can click to edit the alt text they have already added.
pdfjs-editor-new-alt-text-added-button =
    .aria-label = 已新增替代文字
pdfjs-editor-new-alt-text-added-button-label = 已新增替代文字

# This is a button that users can click to open the alt text editor and add alt text when it is not present.
pdfjs-editor-new-alt-text-missing-button =
    .aria-label = 缺少替代文字
pdfjs-editor-new-alt-text-missing-button-label = 缺少替代文字

# This is a button that opens up the alt text modal where users should review the alt text that was automatically generated.
pdfjs-editor-new-alt-text-to-review-button =
    .aria-label = 檢閱替代文字
pdfjs-editor-new-alt-text-to-review-button-label = 檢閱替代文字

# "Created automatically" is a prefix that will be added to the beginning of any alt text that has been automatically generated. After the colon, the user will see/hear the actual alt text description. If the alt text has been edited by a human, this prefix will not appear.
# Variables:
#   $generatedAltText (String) - the generated alt-text.
pdfjs-editor-new-alt-text-generated-alt-text-with-disclaimer = 自動建立：{ $generatedAltText }

## Image alt-text settings

pdfjs-image-alt-text-settings-button =
    .title = 圖片替代文字設定
pdfjs-image-alt-text-settings-button-label = 圖片替代文字設定

pdfjs-editor-alt-text-settings-dialog-label = 圖片替代文字設定
pdfjs-editor-alt-text-settings-automatic-title = 自動替代文字
pdfjs-editor-alt-text-settings-create-model-button-label = 自動建立替代文字
pdfjs-editor-alt-text-settings-create-model-description = 在人們看不到圖片或圖片無法載入時提供建議說明。

pdfjs-editor-alt-text-settings-editor-title = 替代文字編輯器
pdfjs-editor-alt-text-settings-show-dialog-button-label = 新增圖片後立即顯示替代文字編輯器
pdfjs-editor-alt-text-settings-show-dialog-description = 協助您確保所有圖片都有替代文字。
pdfjs-editor-alt-text-settings-close-button = 關閉

## Accessibility labels (announced by screen readers) for objects added to the editor.

pdfjs-editor-highlight-added-alert = 已新增醒目提示
pdfjs-editor-freetext-added-alert = 已新增文字
pdfjs-editor-ink-added-alert = 已新增繪圖
pdfjs-editor-stamp-added-alert = 已新增圖片
pdfjs-editor-signature-added-alert = 已新增簽名

## "Annotations removed" bar

pdfjs-editor-undo-bar-message-highlight = 已移除醒目提示
pdfjs-editor-undo-bar-message-freetext = 已移除文字
pdfjs-editor-undo-bar-message-ink = 已移除繪圖
pdfjs-editor-undo-bar-message-stamp = 已移除圖片
pdfjs-editor-undo-bar-message-signature = 已移除簽名
pdfjs-editor-undo-bar-message-comment = 已移除註解
# Variables:
#   $count (Number) - the number of removed annotations.
pdfjs-editor-undo-bar-message-multiple =
    { $count ->
        [one] 已移除 { $count } 筆註解
       *[other] 已移除 { $count } 筆註解
    }

pdfjs-editor-undo-bar-undo-button =
    .title = 復原
pdfjs-editor-undo-bar-undo-button-label = 復原
pdfjs-editor-undo-bar-close-button =
    .title = 關閉
pdfjs-editor-undo-bar-close-button-label = 關閉

## Add a signature dialog

pdfjs-editor-add-signature-dialog-label = 此對話框可讓使用者建立要加入 PDF 文件的簽名，也能編輯名稱（同時作為替代文字），並可選擇儲存簽名以便重複使用。
pdfjs-editor-add-signature-dialog-title = 新增簽名

## Tab names

# Type is a verb (you can type your name as signature)
pdfjs-editor-add-signature-type-button = 輸入
    .title = 輸入
# Draw is a verb (you can draw your signature)
pdfjs-editor-add-signature-draw-button = 手繪
    .title = 手繪
pdfjs-editor-add-signature-image-button = 圖片
    .title = 圖片

## Tab panels

pdfjs-editor-add-signature-type-input =
    .aria-label = 輸入您的簽名
    .placeholder = 輸入您的簽名
pdfjs-editor-add-signature-draw-placeholder = 繪製您的簽名
pdfjs-editor-add-signature-draw-thickness-range-label = 粗細

# Variables:
#   $thickness (Number) - the thickness (in pixels) of the line used to draw a signature.
pdfjs-editor-add-signature-draw-thickness-range =
    .title = 筆畫粗細：{ $thickness }

pdfjs-editor-add-signature-image-placeholder = 將檔案拖曳至此處上傳
pdfjs-editor-add-signature-image-browse-link =
    { PLATFORM() ->
        [macos] 或選擇圖片檔案
       *[other] 或瀏覽圖片檔案
    }

## Controls

pdfjs-editor-add-signature-description-label = 說明（替代文字）
pdfjs-editor-add-signature-description-input =
    .title = 說明（替代文字）
pdfjs-editor-add-signature-description-default-when-drawing = 簽名


pdfjs-editor-add-signature-clear-button-label = 清除簽名
pdfjs-editor-add-signature-clear-button =
    .title = 清除簽名
pdfjs-editor-add-signature-save-checkbox = 儲存簽名
pdfjs-editor-add-signature-save-warning-message = 您已達到 5 個已儲存簽名的上限。請先移除其中一個才能繼續儲存。
pdfjs-editor-add-signature-image-upload-error-title = 無法上傳圖片
pdfjs-editor-add-signature-image-upload-error-description = 請檢查您的網路連線，或改用其他圖片。
pdfjs-editor-add-signature-image-no-data-error-title = 無法將此圖片轉換為簽名
pdfjs-editor-add-signature-image-no-data-error-description = 請嘗試上傳其他圖片。
pdfjs-editor-add-signature-error-close-button = 關閉

## Dialog buttons

pdfjs-editor-add-signature-cancel-button = 取消
pdfjs-editor-add-signature-add-button = 新增

## Main menu for adding/removing signatures

pdfjs-editor-delete-signature-button1 =
    .title = 移除已儲存的簽名
pdfjs-editor-delete-signature-button-label1 = 移除已儲存的簽名

## Editor toolbar

pdfjs-editor-add-signature-edit-button-label = 編輯說明

## Edit signature description dialog

pdfjs-editor-edit-signature-dialog-title = 編輯說明

## Dialog buttons

pdfjs-editor-edit-signature-update-button = 更新

## Comment popup

pdfjs-show-comment-button =
    .title = 顯示註解

pdfjs-editor-edit-comment-popup-button-label = 編輯註解
pdfjs-editor-edit-comment-popup-button =
    .title = 編輯註解
pdfjs-editor-delete-comment-popup-button-label = 移除註解
pdfjs-editor-delete-comment-popup-button =
    .title = 移除註解

##  Edit a comment dialog

# An existing comment is edited
pdfjs-editor-edit-comment-dialog-title-when-editing = 編輯註解
pdfjs-editor-edit-comment-dialog-save-button-when-editing = 更新

# No existing comment
pdfjs-editor-edit-comment-dialog-title-when-adding = 新增註解
pdfjs-editor-edit-comment-dialog-save-button-when-adding = 新增

pdfjs-editor-edit-comment-dialog-text-input =
    .placeholder = 開始輸入…

pdfjs-editor-edit-comment-dialog-cancel-button = 取消

## Edit a comment button in the editor toolbar

pdfjs-editor-add-comment-button =
    .title = 新增註解

## The view manager is a sidebar displaying different views:
##  - thumbnails;
##  - outline;
##  - attachments;
##  - layers.
## The thumbnails view is used to edit the pdf: remove/insert pages, ...

pdfjs-toggle-views-manager-button1 =
    .title = 管理頁面
pdfjs-toggle-views-manager-notification-button =
    .title = 開啟/關閉側邊欄（文件包含縮圖/大綱/附件/圖層）
pdfjs-toggle-views-manager-button1-label = 管理頁面

pdfjs-views-manager-sidebar =
    .aria-label = 側邊欄
pdfjs-views-manager-sidebar-resizer =
    .aria-label = 調整側邊欄大小
pdfjs-views-manager-view-selector-button =
    .title = 檢視方式
pdfjs-views-manager-view-selector-button-label = 檢視方式
pdfjs-views-manager-pages-title = 頁面
pdfjs-views-manager-outlines-title1 = 文件大綱
    .title = 文件大綱（按兩下可展開或摺疊所有項目）
pdfjs-views-manager-attachments-title = 附件
pdfjs-views-manager-layers-title1 = 圖層
    .title = 圖層（按兩下可將所有圖層重設為預設狀態）

pdfjs-views-manager-pages-option-label = 頁面
pdfjs-views-manager-outlines-option-label = 文件大綱
pdfjs-views-manager-attachments-option-label = 附件
pdfjs-views-manager-layers-option-label = 圖層

pdfjs-views-manager-add-file-button =
    .title = 新增檔案
pdfjs-views-manager-add-file-button-label = 新增檔案

# Variables:
#   $count (Number) - the number of selected pages.
pdfjs-views-manager-pages-status-action-label =
    { $count ->
        [one] 已選取 { $count } 頁
        *[other] 已選取 { $count } 頁
    }
pdfjs-views-manager-pages-status-none-action-label = 選取頁面
pdfjs-views-manager-pages-status-action-button-label = 管理
pdfjs-views-manager-pages-status-copy-button-label = 複製
pdfjs-views-manager-pages-status-cut-button-label = 剪下
pdfjs-views-manager-pages-status-delete-button-label = 刪除
pdfjs-views-manager-pages-status-export-selected-button-label = 匯出選取項目…

# Variables:
#   $count (Number) - the number of selected pages to be cut.
pdfjs-views-manager-status-undo-cut-label =
    { $count ->
        [one] 已剪下 1 頁
        *[other] 已剪下 { $count } 頁
    }

# Variables:
#   $count (Number) - the number of selected pages to be copied.
pdfjs-views-manager-pages-status-undo-copy-label =
    { $count ->
        [one] 已複製 1 頁
        *[other] 已複製 { $count } 頁
    }

# Variables:
#   $count (Number) - the number of selected pages to be deleted.
pdfjs-views-manager-pages-status-undo-delete-label =
    { $count ->
        [one] 已刪除 1 頁
        *[other] 已刪除 { $count } 頁
    }

pdfjs-views-manager-status-undo-button-label = 復原
pdfjs-views-manager-status-done-button-label = 完成
pdfjs-views-manager-status-close-button =
    .title = 關閉
pdfjs-views-manager-status-close-button-label = 關閉

pdfjs-views-manager-paste-button-label = 貼上
pdfjs-views-manager-paste-button-before =
    .title = 貼到第一頁之前

# Variables:
#   $page (Number) - the page number after which the paste button is.
pdfjs-views-manager-paste-button-after =
    .title = 貼到第 { $page } 頁之後

# Badge used to promote a new feature in the UI, keep it as short as possible.
# It's spelled uppercase for English, but it can be translated as usual.
pdfjs-new-badge-content = 新功能

pdfjs-views-manager-waiting-for-file = 正在上傳檔案…

## Digital signature properties (signature verification panel)

pdfjs-digital-signature-properties-button =
    .title = 數位簽章內容
    .aria-label = 數位簽章內容
pdfjs-digital-signature-properties-button-label = 數位簽章內容

## Banner shown above the signature list summarising the overall
## verification state of the document. Each variant is selected by the
## viewer based on the worst per-signature status; one signature is
## enough to lower the banner.
##
## Variables:
##   $count (Number) - number of signatures at the worst level.

pdfjs-digital-signature-properties-banner-verified = 此文件已使用有效的數位簽章簽署
pdfjs-digital-signature-properties-banner-unknown =
    { $count ->
        [one] 此文件已簽署，但有 { $count } 個數位簽章無法驗證
       *[other] 此文件已簽署，但有 { $count } 個數位簽章無法驗證
    }
pdfjs-digital-signature-properties-banner-untrusted =
    { $count ->
        [one] 此文件使用了 { $count } 張不受信任的憑證簽署
       *[other] 此文件使用了 { $count } 張不受信任的憑證簽署
    }
pdfjs-digital-signature-properties-banner-expired =
    { $count ->
        [one] 此文件使用了 { $count } 張已過期的憑證簽署
       *[other] 此文件使用了 { $count } 張已過期的憑證簽署
    }
pdfjs-digital-signature-properties-banner-invalid =
    { $count ->
        [one] 此文件包含 { $count } 個無效的數位簽章
       *[other] 此文件包含 { $count } 個無效的數位簽章
    }
pdfjs-digital-signature-properties-banner-revoked =
    { $count ->
        [one] 此文件使用了 { $count } 張已撤銷的憑證簽署
       *[other] 此文件使用了 { $count } 張已撤銷的憑證簽署
    }

## Per-signature status row. Only three distinct strings are needed:
## the signature crypto either verified (the cert chain may still be
## untrusted/expired/revoked, but that's surfaced on the cert row
## below), or it failed, or its sub-format isn't supported.

pdfjs-digital-signature-properties-status-verified = 狀態：簽章已驗證
pdfjs-digital-signature-properties-status-invalid = 狀態：簽章無效
pdfjs-digital-signature-properties-status-unknown = 狀態：無法驗證（不支援）

## Per-signature certificate row. The variants with an issuer / date in
## parentheses embed fully-localized context — no English fall-through.
##
## Variables:
##   $issuer (String) - issuer or subject common name from the cert.
##   $dateObj (Date)  - notAfter date for the expired-with-date form.

pdfjs-digital-signature-properties-certificate-trusted = 憑證：受信任（{ $issuer }）
pdfjs-digital-signature-properties-certificate-unknown = 憑證：無法使用
pdfjs-digital-signature-properties-certificate-untrusted = 憑證：不受信任
pdfjs-digital-signature-properties-certificate-untrusted-unknown-issuer = 憑證：簽發者未知（{ $issuer }）
pdfjs-digital-signature-properties-certificate-untrusted-self-signed = 憑證：自我簽署（{ $issuer }）
pdfjs-digital-signature-properties-certificate-untrusted-untrusted-issuer = 憑證：簽發者不受信任（{ $issuer }）
pdfjs-digital-signature-properties-certificate-expired = 憑證：已過期
pdfjs-digital-signature-properties-certificate-expired-with-date = 憑證：已過期（{ DATETIME($dateObj, dateStyle: "medium") }）
pdfjs-digital-signature-properties-certificate-revoked = 憑證：已撤銷

##

pdfjs-digital-signature-properties-view-certificate = 檢視憑證

# Shown beneath an invalid signature card to explain why verification
# failed. The text comes from NSS (e.g. "Signature integrity has been
# compromised", "PKCS#7 signature could not be parsed") and is not
# itself localized — it is the underlying error message produced by
# the verification backend.
# Variables:
#   $reason (String) - error message describing why the signature
#                      could not be verified.
pdfjs-digital-signature-properties-reason = 原因：{ $reason }
# Variables:
#   $dateObj (Date) - the signing time from the /Sig dict's /M entry.
pdfjs-digital-signature-properties-timestamp = 時間戳記：{ DATETIME($dateObj, dateStyle: "short", timeStyle: "medium") }
# Variables:
#   $count (Number) - number of nested sub-signatures (one per earlier
#                     incremental revision of the document).
pdfjs-digital-signature-properties-sub-signatures =
    { $count ->
        [one] 子簽章（{ $count }）
       *[other] 子簽章（{ $count }）
    }
