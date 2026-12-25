package com.buddyapps.aldinachbucher;

/**
 * Alle JavaScript-Snippets für die ALDI-Portal-Automation an EINEM Ort.
 * Wenn ALDI das Portal umbaut, ist das ein Fix hier statt einer Suche durch
 * MainActivity und MonitorService.
 *
 * Selektoren: Eingabefelder über type/text, Knöpfe über ihren sichtbaren Text
 * (deutsch und englisch). Stand der Portal-Selektoren: 2026-12.
 */
final class PortalScripts {

    private PortalScripts() {
    }

    /**
     * Liest den Rest-Stand (GB oder MB) und die OTP-Seite, klickt NUR das
     * kostenlose Nachbuchen, wenn unter 1 GB (oder {@code __FORCE__}).
     * Geklickt wird mit einer echten Pointer-Event-Kette an der Elementposition –
     * ein nacktes el.click() ignorieren solche Seiten oft.
     */
    static final String CHECK = "(function(){try{"
            + "function norm(s){return (s||'').toLowerCase().replace(/\\u00a0/g,' ').replace(/\\s+/g,' ').trim();}"
            + "function realClick(el){"
            + "try{"
            + "var r=el.getBoundingClientRect();"
            + "var x=r.left+r.width/2,y=r.top+r.height/2;"
            + "var t=(el.ownerDocument.elementFromPoint(x,y))||el;"
            + "var opts={bubbles:true,cancelable:true,view:el.ownerDocument.defaultView,clientX:x,clientY:y};"
            + "['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(ev){"
            + "var C=(ev.indexOf('pointer')===0&&el.ownerDocument.defaultView.PointerEvent)?el.ownerDocument.defaultView.PointerEvent:el.ownerDocument.defaultView.MouseEvent;"
            + "t.dispatchEvent(new C(ev,opts));});"
            + "return t.tagName;"
            + "}catch(e){el.click();return 'fallback';}"
            + "}"
            + "var docs=[document];"
            + "var fr=document.querySelectorAll('iframe');"
            + "for(var i=0;i<fr.length;i++){try{var d=fr[i].contentDocument;if(d&&d.body)docs.push(d);}catch(e){}}"
            + "var txt='';for(var i=0;i<docs.length;i++){txt+='\\n'+docs[i].body.innerText+'\\n'+docs[i].body.textContent;}"
            + "var otp=/verify otp|verification code|bestätigungscode|sicherheitscode/i.test(txt);"
            + "var rest=null;"
            // Beim Tarif stehen oft zwei Karten im DOM: "Noch 862 MB ... Inland" und
            // "Noch 25,2 GB ... Roaming EU". Wichtig ist das Inland-Volumen - die EU-Karte
            // darf nicht bevorzugt werden, nur weil sie in GB statt MB angegeben ist.
            + "function num(s){s=String(s||'').trim();if(s.indexOf(',')>=0){if(s.indexOf('.')>=0)s=s.replace(/\\./g,'');s=s.replace(',','.');}else if(/^\\d{1,3}(\\.\\d{3})+$/.test(s)){s=s.replace(/\\./g,'');}return s;}"
            + "function toGb(n,u){var v=parseFloat(num(n));if(isNaN(v))return null;return /^mb$/i.test(u)?v/1024:v;}"
            + "function chooseRest(){"
            // 1) Beste Quelle: das kleinste DOM-Element, das genau EINE Volumen-Angabe
            //    und "Inland" (ohne Roaming/Ausland) enthält - die Inland-Karte selbst.
            + "for(var q=0;q<docs.length;q++){"
            + "var els=docs[q].querySelectorAll('*');"
            + "for(var z=0;z<els.length;z++){"
            + "var raw=(els[z].innerText&&els[z].innerText.indexOf('Noch')>=0)?els[z].innerText:(els[z].textContent||'');"
            + "if(raw.indexOf('Noch')<0)continue;"
            + "var t=norm(raw);if(t.length>400)continue;"
            + "var re2=/noch\\s*([\\d.,]+)\\s*(gb|mb)/gi,mm=re2.exec(t);"
            + "if(!mm)continue;if(re2.exec(t))continue;"
            + "if(t.indexOf('inland')>=0&&t.indexOf('roaming')<0&&t.indexOf('ausland')<0&&!/\\beu\\b/.test(t)){"
            + "var dv=toGb(mm[1],mm[2]);if(dv!==null)return dv;}"
            + "}}"
            // 2) Text-Fallback: Die Karten stehen als "Noch <Zahl> ... <Label>" hintereinander,
            //    also entscheidet das erste Label NACH der Zahl (Inland vs Roaming/EU/Ausland).
            + "var re=/Noch\\s*([\\d.,]+)\\s*(GB|MB)/gi,all=[],m;"
            + "while((m=re.exec(txt))!==null){all.push({v:toGb(m[1],m[2]),end:re.lastIndex});}"
            + "var vals={};"
            + "for(var i=0;i<all.length;i++){var x=all[i];if(x.v===null)continue;"
            + "var tail=txt.slice(x.end);"
            + "var ii=tail.search(/\\bInland\\b/i),ir=tail.search(/\\b(?:Roaming|EU|Ausland)\\b/i);"
            + "if(ii>=0&&(ir<0||ii<ir))return x.v;"
            + "if(ir<0||(ii>=0&&ii<ir))vals[String(x.v)]=x.v;}"
            + "var ks=Object.keys(vals);"
            + "return ks.length===1?vals[ks[0]]:null;}"
            // Kein generischer GB/MB-Fallback: lieber "unbekannt" als die falsche Zahl
            // von einem anderen Zähler oder der Roaming-Karte.
            + "rest=chooseRest();"
            + "var hit=null;var cands=[];"
            + "if(!otp&&rest!==null&&(__FORCE__||rest<=1.0)){"
            + "for(var k=0;k<docs.length&&!hit;k++){"
            + "var els=docs[k].querySelectorAll('*');"
            + "for(var j=0;j<els.length;j++){"
            + "var t=norm((els[j].innerText||'')+' '+(els[j].getAttribute('aria-label')||''));"
            + "if((t.indexOf('gb')>=0||t.indexOf('nachbuch')>=0)&&cands.length<10)cands.push(t.slice(0,40));"
            + "var ok=t==='1 gb'||t==='+1 gb'||t==='+ 1 gb'||(t.indexOf('nachbuchen')>=0&&t.length<40);"
            + "var bad=/aufladen|guthaben|kaufen|€|euro|tarif|option|reise|ticket|ändern|wechseln|agb|preisliste/.test(t);"
            + "if(ok&&!bad){hit=els[j];}"
            + "}}"
            + "}"
            + "var clicked=null;"
            + "if(hit){realClick(hit);if(hit.parentElement)realClick(hit.parentElement);clicked=norm(hit.innerText);}"
            + "return JSON.stringify({rest:rest,clicked:clicked,otp:otp,cands:cands,url:location.href,len:txt.length,head:norm(txt).slice(0,160)});"
            + "}catch(e){return JSON.stringify({err:String((e&&e.message)||e)});}"
            + "})()";

    /**
     * Mitschreiber: beobachtet fetch/XHR/Formular-Absendungen der Portal-Seite,
     * damit ein echter Gratis-Buchungsaufruf einmal erfasst und später identisch
     * wiederholt werden kann - nie selbst zusammengebaut.
     */
    static final String HOOK =
            "(function(){try{"
            + "if(window.__rec)return 'schon';window.__rec=[];"
            + "function abs(u){try{return new URL(u,location.href).href;}catch(e){return u||'';}}"
            // Zusätzlich in sessionStorage spiegeln: überlebt eine Navigation nach dem Klick,
            // damit der Buchungsaufruf nicht mit dem alten Dokument verloren geht.
            + "function rec(o){try{o.t=Date.now();if(window.__rec.length<60)window.__rec.push(o);"
            + "try{var s=sessionStorage.getItem('__buddyRec');var a=s?JSON.parse(s):[];a.push(o);if(a.length>80)a.shift();sessionStorage.setItem('__buddyRec',JSON.stringify(a));}catch(e){}"
            + "}catch(e){}}"
            + "function bodyStr(b){try{if(b==null)return '';if(typeof b==='string')return b;"
            + "if(typeof URLSearchParams!=='undefined'&&b instanceof URLSearchParams)return b.toString();"
            + "if(typeof FormData!=='undefined'&&b instanceof FormData){var p=[];b.forEach(function(v,k){p.push(k+'='+v);});return p.join('&');}"
            + "}catch(e){}return '';}"
            + "function hdrs(h){var out={};try{if(!h)return out;"
            + "if(h instanceof Array||(h.length&&typeof h[0]==='object')){for(var i=0;i<h.length;i++){out[h[i][0]]=h[i][1];}}"
            + "else if(typeof h.forEach==='function'){h.forEach(function(v,k){out[k]=v;});}"
            + "else{for(var k in h){out[k]=h[k];}}}catch(e){}return out;}"
            + "var of=window.fetch;if(of){window.fetch=function(){"
            + "var a=arguments[0],init=arguments[1]||{};"
            + "var u=abs((typeof a==='string')?a:(a&&a.url)||'');"
            + "var m=(init.method||'GET').toUpperCase();"
            + "var b=bodyStr(init.body);"
            + "rec({k:'req',m:m,u:u,b:b.slice(0,4000),h:hdrs(init.headers)});"
            + "var p=of.apply(this,arguments);"
            + "try{p.then(function(r){try{r.clone().text().then(function(t){rec({k:'resp',m:m,u:u,s:r.status,b:(t||'').slice(0,600)});});}catch(e){}});}catch(e){}"
            + "return p;};}"
            + "var X=XMLHttpRequest.prototype;var oo=X.open,os=X.send,osh=X.setRequestHeader;"
            + "X.open=function(m,u){this.__m=m;this.__u=u;this.__h={};return oo.apply(this,arguments);};"
            + "X.setRequestHeader=function(k,v){try{this.__h[k]=v;}catch(e){}return osh.apply(this,arguments);};"
            + "X.send=function(b){try{var x=this;"
            + "rec({k:'req',m:(x.__m||'GET').toUpperCase(),u:abs(x.__u),b:bodyStr(b).slice(0,4000),h:x.__h||{}});"
            + "x.addEventListener('load',function(){try{rec({k:'resp',m:(x.__m||'GET').toUpperCase(),u:abs(x.__u),s:x.status,b:(x.responseText||'').slice(0,600)});}catch(e){}});"
            + "}catch(e){}return os.apply(this,arguments);};"
            + "var fs=HTMLFormElement.prototype.submit;"
            + "HTMLFormElement.prototype.submit=function(){try{var fd=new FormData(this);var parts=[];fd.forEach(function(v,k){parts.push(k+'='+v);});"
            + "rec({k:'req',m:'FORM',u:abs(this.action||location.href),b:parts.join('&').slice(0,4000),h:{}});}catch(e){}return fs.apply(this,arguments);};"
            + "return 'ok';}catch(e){return 'fehler '+e;}})()";

    /** Holt die mitgeschriebenen Aufrufe (nur ALDI-Domäne) und leert den Puffer. */
    static final String COLLECT =
            "(function(){try{var a=window.__rec||[];window.__rec=[];"
            + "try{var s=sessionStorage.getItem('__buddyRec');if(s){var b=JSON.parse(s);if(b&&b.length)a=a.concat(b);sessionStorage.removeItem('__buddyRec');}}catch(e){}"
            + "return JSON.stringify(a.filter(function(x){return /^https?:\\/\\/[^\\/]*alditalk/i.test(x.u||'');}));"
            + "}catch(e){return '[]';}})()";

    /**
     * Trägt den 6-stelligen Code in die OTP-Felder ein (native Setter für React-Seiten)
     * und drückt „Verify OTP"/„Bestätigen".
     */
    static String fillOtp(String code) {
        // Nur Ziffern: der Code wird in JavaScript eingesetzt, alles andere wäre eine Lücke.
        String digits = code == null ? "" : code.replaceAll("[^0-9]", "");
        return "(function(){"
                + "var code='" + digits + "';"
                + "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "var inputs=[].slice.call(document.querySelectorAll('input'));"
                + "var fields=inputs.filter(function(i){return i.offsetParent!==null&&(i.maxLength===1||i.type==='tel'||i.type==='number'||i.type==='text');});"
                + "var digits=code.split('');"
                + "if(fields.length>=digits.length){"
                + "for(var k=0;k<digits.length;k++){"
                + "var f=fields[k];f.focus();setter.call(f,digits[k]);"
                + "f.dispatchEvent(new Event('input',{bubbles:true}));"
                + "f.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}}"
                + "var btns=document.querySelectorAll('button,a,[role=button]');var verified=null;"
                + "for(var b=0;b<btns.length;b++){"
                + "var t=(btns[b].innerText||'').toLowerCase();"
                + "if(t.indexOf('verify')>=0||t.indexOf('bestätigen')>=0){btns[b].click();verified=t.trim();break;}"
                + "}"
                + "return JSON.stringify({fields:fields.length,verify:verified});"
                + "})()";
    }

    /** Füllt Rufnummer/Passwort unsichtbar in die ALDI-Anmeldeseite und klickt weiter. */
    static String fillLogin(String num, String pw) {
        return "(function(){"
                + "var num='" + JsString.quote(num) + "',pw='" + JsString.quote(pw) + "';"
                + "function setVal(el,v){"
                + "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "el.focus();setter.call(el,v);"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));"
                + "el.dispatchEvent(new Event('change',{bubbles:true}));}"
                + "function realClick(el){"
                + "try{var r=el.getBoundingClientRect();var x=r.left+r.width/2,y=r.top+r.height/2;"
                + "var t=el.ownerDocument.elementFromPoint(x,y)||el;"
                + "var opts={bubbles:true,cancelable:true,view:el.ownerDocument.defaultView,clientX:x,clientY:y};"
                + "['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(ev){"
                + "var C=(ev.indexOf('pointer')===0&&el.ownerDocument.defaultView.PointerEvent)?el.ownerDocument.defaultView.PointerEvent:el.ownerDocument.defaultView.MouseEvent;"
                + "t.dispatchEvent(new C(ev,opts));});"
                + "}catch(e){el.click();}}"
                + "var docs=[document];"
                + "var fr=document.querySelectorAll('iframe');"
                + "for(var i=0;i<fr.length;i++){try{var d=fr[i].contentDocument;if(d&&d.body)docs.push(d);}catch(e){}}"
                + "var txt='';docs.forEach(function(d){txt+='\\n'+d.body.innerText;});"
                + "if(/verify otp|verification code|bestätigungscode|sicherheitscode/i.test(txt))return JSON.stringify({state:'otp'});"
                + "var filled=0;"
                + "docs.forEach(function(d){"
                + "[].slice.call(d.querySelectorAll('input')).forEach(function(i){"
                + "if(i.offsetParent===null)return;"
                + "var t=(i.type||'text').toLowerCase();"
                + "if(t==='password'){if(i.value!==pw){setVal(i,pw);filled++;}return;}"
                + "if(t==='checkbox'){if(!i.checked)i.click();return;}"
                + "if((t==='text'||t==='tel'||t==='number'||t==='email')&&!i.value){setVal(i,num);filled++;}"
                + "});});"
                + "var hit=null;"
                + "docs.forEach(function(d){"
                + "[].slice.call(d.querySelectorAll('*')).forEach(function(el){"
                + "var t=(el.innerText||'').trim().toLowerCase();"
                + "if((t==='anmelden'||t==='weiter'||t==='einloggen')&&(!hit||t.length<hit[0].length))hit=[t,el];"
                + "});});"
                + "if(hit)realClick(hit[1]);"
                + "return JSON.stringify({state:'filled',filled:filled,clicked:hit?hit[0]:null});"
                + "})()";
    }
}
