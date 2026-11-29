package com.yoyo.reminder.core.domain.importing.edu

/**
 * JavaScript run in the import WebView after the user has logged in. It returns a JSON string
 * `{"system":"zf|qz|urp|eams|auto","url":…,"payload":…}`:
 *  - 正方 / URP: the timetable JSON fetched from the system's own endpoint with the page's session cookies;
 *  - 强智: the `xskb_list.do` page (fetched if the current page is not the timetable);
 *  - EAMS and unknown systems: the HTML of the page and all same-origin frames (timetables usually live in an
 *    iframe), which the parsers or AI recognition read.
 * Synchronous XHR is used on purpose: evaluateJavascript returns the script's value, not a promise.
 */
object EduCaptureScript {
    fun build(system: EduSystem): String = SCRIPT.replace("__SYSTEM__", system.id)

    /** Only the page and frame HTML, for AI web recognition. */
    const val PAGE_HTML = """
(function(){
  function collect(w, depth){
    var out = '';
    try { out = w.document.documentElement.outerHTML; } catch (e) { return ''; }
    if (depth > 3) return out;
    for (var i = 0; i < w.frames.length; i++) {
      try { out += '\n<!-- frame -->\n' + collect(w.frames[i], depth + 1); } catch (e) {}
    }
    return out;
  }
  return collect(window, 0);
})();
"""

    private const val SCRIPT = """
(function(){
  function collect(w, depth){
    var out = '';
    try { out = w.document.documentElement.outerHTML; } catch (e) { return ''; }
    if (depth > 3) return out;
    for (var i = 0; i < w.frames.length; i++) {
      try { out += '\n<!-- frame -->\n' + collect(w.frames[i], depth + 1); } catch (e) {}
    }
    return out;
  }
  function req(method, url, body){
    try {
      var x = new XMLHttpRequest();
      x.open(method, url, false);
      x.setRequestHeader('X-Requested-With', 'XMLHttpRequest');
      if (body) x.setRequestHeader('Content-Type', 'application/x-www-form-urlencoded;charset=UTF-8');
      x.send(body || null);
      return x.status >= 200 && x.status < 300 ? x.responseText : '';
    } catch (e) { return ''; }
  }
  function val(sel){
    var all = [document];
    for (var i = 0; i < window.frames.length; i++) { try { all.push(window.frames[i].document); } catch (e) {} }
    for (var j = 0; j < all.length; j++) { var el = all[j].querySelector(sel); if (el && el.value) return el.value; }
    return '';
  }
  var href = location.href;
  var html = collect(window, 0);
  var sys = '__SYSTEM__';
  if (sys === 'auto') {
    if (/jwglxt/i.test(href) || /xskbcx|zftal/i.test(html)) sys = 'zf';
    else if (/\/jsxsd\//i.test(href) || /kbtable/.test(html)) sys = 'qz';
    else if (/TaskActivity|courseTableForStd|\/eams\//i.test(html + href)) sys = 'eams';
    else if (/\/student\/|urpSoft|thisSemesterCurriculum/i.test(href + html)) sys = 'urp';
  }
  var payload = '';
  if (sys === 'zf') {
    var i = href.toLowerCase().indexOf('/jwglxt');
    var base = i >= 0 ? href.substring(0, i + 7) : location.origin;
    var xnm = val('#xnm'), xqm = val('#xqm');
    if (!xnm) {
      var d = new Date(), y = d.getFullYear(), m = d.getMonth() + 1;
      if (m >= 8) { xnm = '' + y; xqm = '3'; } else if (m == 1) { xnm = '' + (y - 1); xqm = '3'; } else { xnm = '' + (y - 1); xqm = '12'; }
    }
    payload = req('POST', base + '/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151', 'xnm=' + xnm + '&xqm=' + xqm + '&kzlx=ck');
    if (payload.indexOf('kbList') < 0) payload = html;
  } else if (sys === 'urp') {
    payload = req('GET', location.origin + '/student/courseSelect/thisSemesterCurriculum/ajaxStudentSchedule/curr/callback');
    if (payload.indexOf('xkxx') < 0) payload = req('GET', location.origin + '/student/courseSelect/thisSemesterCurriculum/ajaxStudentSchedule/past/callback');
    if (payload.indexOf('xkxx') < 0) payload = html;
  } else if (sys === 'qz') {
    if (html.indexOf('kbtable') >= 0) { payload = html; }
    else {
      var k = href.toLowerCase().indexOf('/jsxsd');
      payload = req('GET', (k >= 0 ? href.substring(0, k) : location.origin) + '/jsxsd/xskb/xskb_list.do') || html;
    }
  } else {
    payload = html;
  }
  return JSON.stringify({ system: sys, url: href, payload: payload });
})();
"""
}
