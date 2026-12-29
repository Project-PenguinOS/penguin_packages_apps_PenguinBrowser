/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.penguin.browser.core

import android.text.TextUtils
import org.json.JSONObject

object Scripts {
    /** Tells the app how far down the page is, whether a pull or a pinch is the app's, and which hosts were stopped. */
    /** Tells when a page asks for protected video, which WebKit has no key for. */
    const val GUARD =
        """
(function(){
  if(!isSecureContext) return;
  var p=Navigator.prototype, old=p.requestMediaKeySystemAccess;
  p.requestMediaKeySystemAccess=function requestMediaKeySystemAccess(name){
    if(/widevine/i.test(name)) document.dispatchEvent(new CustomEvent('penguin-guard'));
    return old?old.apply(this,arguments):Promise.reject(new DOMException('Unsupported keySystem or supportedConfigurations.','NotSupportedError'));
  };
})();
"""

    const val WATCH =
        """
(function(){
  var h=webkit.messageHandlers.app;
  addEventListener('error',function(e){
    var t=e.target; if(!t||t===window) return;
    try{ h.postMessage('b'+new URL(t.src||t.href,location.href).hostname); }catch(x){}
  },true);
  document.addEventListener('penguin-guard',function(){
    var n=0;
    h.postMessage('g0');
    (function look(){ if(document.querySelector('video,audio')) h.postMessage('g1'); else if(++n<10) setTimeout(look,1000); })();
  });
  if(top!==self) return;
  var last=-1, asked=0;
  function tell(){ asked=0; var y=Math.max(0,Math.round(scrollY)); if(y!==last){last=y;h.postMessage('y'+y);} }
  addEventListener('scroll',function(){ if(!asked) asked=requestAnimationFrame(tell); },{passive:true});
  addEventListener('touchstart',function(e){
    var pull=scrollY<=0, pinch=true, root=document.documentElement;
    if(/none|contain/.test(getComputedStyle(root).overscrollBehaviorY+(document.body?getComputedStyle(document.body).overscrollBehaviorY:''))) pull=false;
    for(var t=e.target;t&&t.nodeType==1&&t!==root;t=t.parentElement){
      if(t.scrollTop>0) pull=false;
      var a=getComputedStyle(t).touchAction;
      if(a=='none') pull=pinch=false; else if(/^pan-/.test(a)&&!/pinch-zoom/.test(a)) pinch=false;
    }
    if(e.touches.length<2) h.postMessage('t'+(pull?1:0));
    h.postMessage('p'+(pinch?1:0));
  },{passive:true,capture:true});
  var said='', due=0;
  function chosen(){
    due=0;
    var s=getSelection(), f=document.activeElement, m='';
    if(f&&/^(INPUT|TEXTAREA)$/.test(f.tagName)){
      var a=null; try{ a=f.selectionStart; }catch(x){}
      if(a!==null&&f.selectionEnd>a&&f.type!='password'){ var r=f.getBoundingClientRect(); m={field:true,ax:r.left,ay:r.top,ah:r.height,bx:r.right,by:r.top,bh:r.height}; }
    } else if(s.rangeCount&&!s.isCollapsed&&String(s).trim()){
      var g=s.getRangeAt(0), l=Array.prototype.filter.call(g.getClientRects(),function(r){return r.width>0&&r.height>0;});
      if(l.length){ var p=l[0], q=l[l.length-1]; m={ax:p.left,ay:p.top,ah:p.height,bx:q.right,by:q.top,bh:q.height}; if(f&&f.isContentEditable) m.edit=true; }
    }
    m=m&&JSON.stringify(m);
    if(m!==said){ said=m; h.postMessage('s'+m); }
  }
  function choose(){ if(!due) due=requestAnimationFrame(chosen); }
  document.addEventListener('selectionchange',choose);
  addEventListener('scroll',function(){ if(said) choose(); },{passive:true,capture:true});
  addEventListener('resize',choose);
  addEventListener('touchmove',function(e){ if(e.defaultPrevented) h.postMessage('t0'); },{passive:true});
})()
"""

    /** Selects the word at a point. */
    const val WORD =
        """function(x,y){
  var f=document.activeElement;
  if(f&&/^(INPUT|TEXTAREA)$/.test(f.tagName)){
    if(!f.value||f.type=='password') return false;
    try{ var c=f.selectionStart, v=f.value, a=c, b=c;
      while(a>0&&!/\s/.test(v[a-1])) a--; while(b<v.length&&!/\s/.test(v[b])) b++;
      if(a==b) return false; f.setSelectionRange(a,b); return true;
    }catch(e){ return false; }
  }
  var r=document.caretRangeFromPoint(x,y); if(!r||r.startContainer.nodeType!=3) return false;
  var n=r.startContainer, t=n.data, i=r.startOffset;
  if(getComputedStyle(n.parentElement).webkitUserSelect=='none') return false;
  var g=document.createRange(), s=getSelection();
  for(var w of new Intl.Segmenter(undefined,{granularity:'word'}).segment(t)){
    if(!w.isWordLike||w.index>i||w.index+w.segment.length<i) continue;
    g.setStart(n,w.index); g.setEnd(n,w.index+w.segment.length);
    for(var q of g.getClientRects()) if(x>q.left-12&&x<q.right+12&&y>q.top-12&&y<q.bottom+12){ s.removeAllRanges(); s.addRange(g); return true; }
  }
  return false;
}"""

    /** Moves one end of the selection to a point, scrolling when that is near an edge. */
    const val STRETCH =
        """function(end,x,y){
  var s=getSelection(); if(!s.rangeCount) return false;
  var r=s.getRangeAt(0), by=y<70?-14:y>innerHeight-130?14:0;
  if(by) scrollBy({top:by,behavior:'instant'});
  var c=document.caretRangeFromPoint(Math.min(Math.max(x,1),innerWidth-1),Math.min(Math.max(y,1),innerHeight-1));
  if(!c||getComputedStyle(c.startContainer.nodeType==3?c.startContainer.parentElement:c.startContainer).webkitUserSelect=='none') return !!by;
  var g=r.cloneRange();
  if(end){ if(c.compareBoundaryPoints(Range.START_TO_START,r)<=0) return !!by; g.setEnd(c.startContainer,c.startOffset); }
  else { if(c.compareBoundaryPoints(Range.END_TO_END,r)>=0) return !!by; g.setStart(c.startContainer,c.startOffset); }
  if(!g.collapsed&&String(g)){ s.removeAllRanges(); s.addRange(g); }
  return !!by;
}"""

    /** Turns a light page dark in dark mode, and pictures back to what they were. */
    const val DARK =
        """
(function(){
  if(!matchMedia('(prefers-color-scheme:dark)').matches) return;
  var root=document.documentElement, body=document.body; if(!body) return;
  if(/dark/.test(getComputedStyle(root).colorScheme)) return;
  function light(e){
    var m=getComputedStyle(e).backgroundColor.match(/[\d.]+/g);
    return !m||m.length>3&&+m[3]<.5?null:(.3*m[0]+.59*m[1]+.11*m[2])/255;
  }
  // What shows, not what the page says: many dark sites have a white page under dark boxes.
  function dark(){
    var n=0;
    [[.5,.08],[.1,.3],[.5,.4],[.9,.6],[.5,.8]].forEach(function(p){
      for(var e=document.elementFromPoint(innerWidth*p[0],innerHeight*p[1]),l=null;e&&l===null;e=e.parentElement) l=light(e);
      if(l!==null&&l<.4) n++;
    });
    if(n>2) return true;
    var pale=0, all=0;
    Array.prototype.slice.call(document.querySelectorAll('h1,h2,h3,p,li,a'),0,150).forEach(function(e){
      if(!e.offsetHeight||!e.textContent.trim()) return;
      var m=getComputedStyle(e).color.match(/[\d.]+/g); if(!m) return;
      all++; if(.3*m[0]+.59*m[1]+.11*m[2]>150) pale++;
    });
    return all>4&&pale>all/2;
  }
  if(dark()) return;
  addEventListener('load',function(){ if(dark()) s.remove(); });
  var s=document.createElement('style'); s.id='penguin-dark';
  s.textContent='@media screen{html{filter:invert(.92) hue-rotate(180deg);background:#fff}'+
    'img,video,canvas,iframe,embed,object,[style*="url("]{filter:invert(1) hue-rotate(180deg)}[style*="url("] img{filter:none}}';
  root.appendChild(s);
})()
"""

    /** The page's own colour, and whether it reads like an article. */
    const val INSPECT =
        """
(function(){
  var c=null;
  for(var e=document.elementFromPoint(innerWidth/2,2);e&&!c;e=e.parentElement){
    var k=getComputedStyle(e).backgroundColor, a=k.match(/[\d.]+/g);
    if(a&&(a.length<4||+a[3]>.5)) c=k;
  }
  if(!c){ var m=document.querySelector('meta[name="theme-color"]:not([media])'); c=m&&m.content; }
  if(!c||!CSS.supports('color',c)) {
    c=getComputedStyle(document.body||document.documentElement).backgroundColor;
    if(/, 0\)$/.test(c)||c=='transparent') c=getComputedStyle(document.documentElement).backgroundColor;
  }
  var x=document.createElement('canvas').getContext('2d'); x.fillStyle='#ffffff';
  if(/, 0\)$/.test(c)) c='#ffffff';
  x.fillStyle=c; x.fillRect(0,0,1,1);
  var d=x.getImageData(0,0,1,1).data, n=0;
  if(document.getElementById('penguin-dark')) { var q=Math.max(d[0],d[1],d[2])+Math.min(d[0],d[1],d[2]); for(var i=0;i<3;i++) d[i]=235-(q-d[i])*.84; }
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
