/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.text.TextUtils
import org.json.JSONObject

object Scripts {
    /** The page's own colour, and whether it reads like an article. */
    const val INSPECT =
        """
(function(){
  var m=document.querySelector('meta[name="theme-color"]:not([media])'), c=m&&m.content;
  if(!c||!CSS.supports('color',c)) {
    c=getComputedStyle(document.body||document.documentElement).backgroundColor;
    if(/, 0\)$/.test(c)||c=='transparent') c=getComputedStyle(document.documentElement).backgroundColor;
  }
  var x=document.createElement('canvas').getContext('2d'); x.fillStyle='#ffffff';
  if(/, 0\)$/.test(c)) c='#ffffff';
  x.fillStyle=c; x.fillRect(0,0,1,1);
  var d=x.getImageData(0,0,1,1).data, n=0;
  document.querySelectorAll('p').forEach(function(p){var l=(p.textContent||'').trim().length; if(l>80)n+=l;});
  return JSON.stringify({r:d[0],g:d[1],b:d[2],text:n});
})()
"""

    /** Leaves room for the floating bar under the page's end and under things fixed to its bottom. */
    fun room(px: Int) =
        """
(function(){
  if(window.__penguinRoom) return; window.__penguinRoom=1;
  var room=$px, moved=[];
  var s=document.createElement('style');
  s.textContent='@media screen{body::after{content:"";display:block;clear:both;height:'+room+'px}}';
  (document.head||document.documentElement).appendChild(s);
  function lift(){
    moved=moved.filter(function(e){return e.isConnected;});
    var h=innerHeight, w=innerWidth;
    [0.12,0.5,0.88].forEach(function(f){
      document.elementsFromPoint(w*f,h-4).slice(0,4).forEach(function(e){
        for(;e&&e!==document.body&&e!==document.documentElement;e=e.parentElement){
          if(getComputedStyle(e).position!=='fixed') continue;
          var r=e.getBoundingClientRect();
          if(r.height<h*0.6&&r.bottom>h-8&&moved.indexOf(e)<0){e.style.translate='0 -'+room+'px';moved.push(e);}
          break;
        }
      });
    });
  }
  var t=0; function later(){ if(!t) t=setTimeout(function(){t=0;lift();},300); }
  lift(); addEventListener('scroll',later,{passive:true});
  new MutationObserver(later).observe(document.documentElement,{childList:true,subtree:true});
})()
"""

    /** Lets the reader of the page tap things to hide; finishPick returns selectors for them. */
    const val PICK =
        """
(function(){
  if(window.__penguinPick) return;
  var picked=[];
  function path(e){
    var out=[];
    for(;e&&e!==document.body&&e.nodeType==1;e=e.parentElement){
      if(e.id&&/^[A-Za-z][\\w-]*$/.test(e.id)){out.unshift('#'+e.id);break;}
      out.unshift(e.tagName.toLowerCase()+':nth-of-type('+(1+Array.prototype.filter.call(e.parentElement.children,function(s){return s.tagName==e.tagName;}).indexOf(e))+')');
    }
    return out.join('>');
  }
  function tap(ev){
    ev.preventDefault(); ev.stopImmediatePropagation();
    if(ev.type!='click') return;
    var e=ev.target; if(e===document.body||e===document.documentElement) return;
    var r=e.getBoundingClientRect();
    while(e.parentElement&&e.parentElement!==document.body){
      var q=e.parentElement.getBoundingClientRect();
      if(q.width*q.height>r.width*r.height*1.4+1) break;
      e=e.parentElement;
    }
    picked.push(path(e)); e.style.transition='opacity .25s,scale .25s'; e.style.opacity=0; e.style.scale=.94;
    setTimeout(function(){e.style.setProperty('display','none','important');},250);
  }
  ['click','mousedown','mouseup','pointerdown','pointerup'].forEach(function(t){addEventListener(t,tap,true);});
  window.__penguinPick=function(){
    ['click','mousedown','mouseup','pointerdown','pointerup'].forEach(function(t){removeEventListener(t,tap,true);});
    window.__penguinPick=null; return JSON.stringify(picked);
  };
})()
"""

    const val PICK_DONE = "window.__penguinPick?window.__penguinPick():'[]'"

    fun hide(selectors: List<String>) =
        "(function(){var s=document.createElement('style');s.textContent=" +
            JSONObject.quote(selectors.joinToString(",") + "{display:none!important}") +
            ";document.documentElement.appendChild(s)})()"

    private const val READ =
        """
(function(){
  function gone(e){
    if(e.getAttribute('aria-hidden')=='true') return true;
    var h=e.getAttribute('hidden'); if(h=='until-found') return false;
    return h!==null||getComputedStyle(e).display=='none';
  }
  var score=new Map(), best=null, top=0;
  document.querySelectorAll('p,blockquote,pre,li').forEach(function(e){
    if(e.closest('nav,aside,footer,header,form,table,[role=navigation]')) return;
    var n=(e.textContent||'').trim().length; if(n<60||e.tagName=='LI'&&n<140) return;
    var links=0; e.querySelectorAll('a').forEach(function(l){links+=l.textContent.length;});
    n*=1-Math.min(1,links/n);
    for(var u=e.parentElement,k=1;u&&u!==document.documentElement&&k>.1;u=u.parentElement,k*=.75) score.set(u,(score.get(u)||0)+n*k);
  });
  score.forEach(function(n,e){ if(n>top){top=n;best=e;} });
  if(!best) return '{}';
  var out=[], skip=/^(NAV|ASIDE|FOOTER|FORM|BUTTON|SCRIPT|STYLE|NOSCRIPT|IFRAME|SVG|TEMPLATE)$/i;
  (function walk(e){
    for(var i=0;i<e.children.length&&out.length<1500;i++){
      var c=e.children[i], g=c.tagName.toUpperCase();
      if(skip.test(g)||g=='TABLE'||/navigation|menu/.test(c.getAttribute('role')||'')||/reference|reflist|footnote/i.test(c.className)||gone(c)) continue;
      var x=(c.innerText||c.textContent||'').trim();
      if(/^H[1-6]$/.test(g)){ if(x) out.push(['h',x]); }
      else if(g=='P'||g=='BLOCKQUOTE'||g=='PRE'||g=='FIGCAPTION'){
        c.querySelectorAll('img').forEach(pic);
        if(x) out.push([g=='P'?'p':g=='PRE'?'c':g=='FIGCAPTION'?'f':'q',x]); }
      else if(g=='LI'){ if(x) out.push(['l',x]); }
      else if(g=='IMG') pic(c);
      else walk(c);
    }
  })(best);
  function pic(m){var u=m.currentSrc||m.src; if(/^https:/.test(u)&&Math.max(m.naturalWidth,m.width,+m.getAttribute('width')||0)>=200) out.push(['i',u]);}
  var h=document.querySelector('h1');
  return JSON.stringify({title:(h&&h.innerText.trim())||document.title,blocks:out});
})()
"""

    val article get() = READ

    /** Builds a plain page from what [article] returned; null if there is nothing to read. */
    fun readerPage(json: String, host: String): String? {
        val o = JSONObject(json)
        val blocks = o.optJSONArray("blocks") ?: return null
        val body = StringBuilder()
        val heads = ArrayList<String>()
        var chars = 0
        val title = o.optString("title")
        for (i in 0 until blocks.length()) {
            val b = blocks.getJSONArray(i)
            val raw = b.getString(1)
            val text = TextUtils.htmlEncode(raw)
            when (b.getString(0)) {
                "h" ->
                    if (raw != title) {
                        body.append("<h2 id=h${heads.size}>$text</h2>")
                        heads += raw
                    }
                "p" -> body.append("<p>$text</p>")
                "q" -> body.append("<blockquote>$text</blockquote>")
                "c" -> body.append("<pre>$text</pre>")
                "l" -> body.append("<p class=l>$text</p>")
                "f" -> body.append("<p class=f>$text</p>")
                "i" -> body.append("<img src=\"$text\">")
            }
            if (b.getString(0) != "i") chars += raw.length
        }
        if (chars < 400) return null
        val minutes = maxOf(1, chars / 1100)
        val points = if (chars > 2500) keyPoints(paragraphs(json)) else emptyList()
        val summary =
            if (points.isEmpty()) ""
            else "<div class=k><b>Key points</b>" + points.joinToString("") { "<p class=l>${TextUtils.htmlEncode(it)}</p>" } + "</div>"
        val contents =
            if (heads.size < 3) ""
            else "<details class=k><summary>Contents</summary>" +
                heads.mapIndexed { i, h -> "<p class=l><a href=\"#h$i\">${TextUtils.htmlEncode(h)}</a></p>" }.joinToString("") + "</details>"
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src https:; style-src 'unsafe-inline'">
<style>
:root{color-scheme:light dark}
body{margin:0;padding:28px 22px 130px;font:19px/1.62 serif;background:#f7faf9;color:#1b2a2f;overflow-wrap:anywhere}
h1{font:700 29px/1.2 sans-serif;margin:0 0 8px} h2{font:700 21px/1.3 sans-serif;margin:32px 0 8px}
.m{font:14px sans-serif;color:#4d7a80;margin:0 0 26px} p{margin:0 0 18px}
.l{padding-left:20px;position:relative;margin-bottom:10px}.l::before{content:"";position:absolute;left:3px;top:.68em;width:6px;height:6px;border-radius:3px;background:#1c8c97}
.f{font:14px/1.4 sans-serif;opacity:.7;margin-top:-8px}
img{max-width:100%;height:auto;border-radius:14px;margin:8px 0 18px;display:block}
blockquote{margin:0 0 18px;padding:2px 0 2px 16px;border-left:3px solid #1c8c97;font-style:italic;white-space:pre-line}
.k{background:#1c8c9718;border-radius:18px;padding:16px 18px 8px;margin:0 0 24px;font:16px/1.5 sans-serif}.k b,.k summary{display:block;margin-bottom:8px;font-weight:700}.k a{color:inherit}
pre{font-size:14px;overflow-x:auto;padding:14px;border-radius:12px;background:#0001}
@media(prefers-color-scheme:dark){body{background:#10191c;color:#d5e2e3}.m{color:#7fc3c9}pre{background:#fff1}}
</style></head><body><h1>${TextUtils.htmlEncode(title)}</h1>
<p class=m>${TextUtils.htmlEncode(host)} · $minutes min read</p>$summary$contents$body</body></html>"""
    }

    fun paragraphs(json: String): List<String> {
        val a = JSONObject(json).optJSONArray("blocks") ?: return emptyList()
        return List(a.length()) { a.getJSONArray(it) }.filter { it.getString(0) in "phlq" }.map { it.getString(1) }
    }

    /** The three sentences whose words come up most across the text, in reading order. */
    fun keyPoints(paragraphs: List<String>): List<String> {
        val sentences =
            paragraphs.flatMap { it.split(Regex("(?<=[.!?।])\\s+")) }.map { it.trim() }.filter { it.length in 50..260 }.take(400)
        if (sentences.size < 8) return emptyList()
        fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 4 }
        val count = HashMap<String, Int>()
        sentences.forEach { s -> words(s).toSet().forEach { count.merge(it, 1, Int::plus) } }
        return sentences.withIndex()
            .sortedByDescending { (i, s) ->
                val w = words(s)
                w.sumOf { count[it]!! - 1 } / (w.size + 6.0) * (if (i < 6) 1.25 else 1.0)
            }
            .take(3).sortedBy { it.index }.map { it.value }
    }
}
