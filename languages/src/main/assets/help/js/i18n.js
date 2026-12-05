// ヘルプの各ページに訳を当てる。jQuery は使わない（biwa:// のページなので fetch でなく XMLHttpRequest で読む）。

function getJson(url, callback) {
  var xhr = new XMLHttpRequest();
  xhr.open("GET", url);
  xhr.onload = function() {
    var data = null;
    if (xhr.status === 0 || (xhr.status >= 200 && xhr.status < 300)) {
      try {
        data = JSON.parse(xhr.responseText);
      } catch (e) {
        data = null;
      }
    }
    callback(data);
  };
  xhr.onerror = function() {
    callback(null);
  };
  xhr.send();
}

function getTranslation(page, callback) {
  // 端末の言語の訳（無ければ空）と、英語の訳（足りない項目の代わり）を両方読んでから当てる
  var translation, fallback, left = 2;
  function done() {
    if (--left === 0) callback(translation || {}, fallback || {});
  }
  getJson("raw/" + page + ".json", function(result) {
    translation = result;
    done();
  });
  getJson("locale/en/" + page + ".json", function(result) {
    fallback = result;
    done();
  });
}

function getParam(name, url) {
  if (!url) url = window.location.href;
  name = name.replace(/[\[\]]/g, "\\$&");
  var regex = new RegExp("[?&]" + name + "(=([^&#]*)|&|#|$)"),
    results = regex.exec(url);
  if (!results) return null;
  if (!results[2]) return '';
  return decodeURIComponent(results[2].replace(/\+/g, " "));
}

function applyTranslation(page) {
  getTranslation(page, function(translation, fallback) {
    document.querySelectorAll('[data-i18n]').forEach(function(element) {
      var key = element.getAttribute('data-i18n');
      var item = translation[key];
      if (item !== null && !item) item = fallback[key];
      if (item && item.length != 0) element.innerHTML = item;
    });
  });
}

document.addEventListener("DOMContentLoaded", function() {
  var page = window.location.pathname.split('/');
  page = page[page.length - 1].split('.')[0];
  applyTranslation(page);

  // JS が動くときだけ出す部品（index.html の「よくある質問」など）
  document.querySelectorAll('.needJs').forEach(function(element) {
    element.style.display = element.tagName === 'A' ? 'inline' : 'block';
  });

  var b = window.location.hash;
  if (b) {
    if (b.startsWith("#")) {
      b = b.substr(1);
    }
    var a = document.getElementById(b);
    if (a) {
      a.open = true;
      a.scrollIntoView(true);
    }
  }
});
