#!/usr/bin/env python3
"""Tiny password-protected chat web UI (ChatGPT-style) proxying to local llama-server."""
import json, os, secrets, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookies import SimpleCookie

PASSWORD = os.environ.get("AI_PASSWORD", "")
LLAMA = os.environ.get("LLAMA_URL", "http://127.0.0.1:8081")
PORT = int(os.environ.get("WEB_PORT", "8080"))
TOKEN = secrets.token_hex(16)

PAGE = r"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>DeepSeek-R1-Distill-Qwen-1.5B</title>
<style>
*{box-sizing:border-box}
:root{--bg:#212121;--side:#171717;--composer:#2f2f2f;--text:#ececec;--muted:#b4b4b4;--hover:#2f2f2f;--border:#ffffff1a}
html,body{height:100%}
body{margin:0;background:var(--bg);color:var(--text);font:16px/1.6 -apple-system,"Segoe UI",system-ui,"PingFang SC","Microsoft YaHei",sans-serif;display:flex;overflow:hidden}
/* sidebar */
#side{width:260px;background:var(--side);display:flex;flex-direction:column;padding:10px 8px;flex:none;transition:margin .2s}
#side.hide{margin-left:-260px}
.side-btn{display:flex;align-items:center;gap:10px;padding:9px 10px;border-radius:10px;cursor:pointer;font-size:14px;color:var(--text);border:0;background:none;width:100%;text-align:left}
.side-btn:hover{background:var(--hover)}
.side-label{font-size:12px;color:var(--muted);padding:14px 10px 4px}
.side-item{padding:8px 10px;border-radius:10px;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;cursor:pointer}
.side-item:hover,.side-item.on{background:var(--hover)}
#side-foot{margin-top:auto;padding:10px;font-size:13px;color:var(--muted);display:flex;gap:10px;align-items:center}
.avatar{width:28px;height:28px;border-radius:50%;background:#10a37f;color:#fff;display:grid;place-items:center;font-size:13px;flex:none}
/* main */
#main{flex:1;display:flex;flex-direction:column;min-width:0}
header{display:flex;align-items:center;gap:6px;padding:10px 14px}
.icon-btn{background:none;border:0;color:var(--muted);cursor:pointer;padding:7px;border-radius:8px;display:grid;place-items:center}
.icon-btn:hover{background:var(--hover);color:var(--text)}
#model{font-size:17px;font-weight:600;padding:6px 10px;border-radius:10px;cursor:default}
#model span{color:var(--muted);font-weight:400}
#model:hover{background:var(--hover)}
#scroll{flex:1;overflow-y:auto}
#col{max-width:768px;margin:0 auto;padding:8px 20px 24px;display:flex;flex-direction:column;gap:26px}
#hello{text-align:center;font-size:28px;font-weight:600;margin:18vh 0 0}
.turn{display:flex;flex-direction:column}
.me{align-self:flex-end;background:var(--composer);border-radius:24px;padding:10px 18px;max-width:75%;white-space:pre-wrap;word-break:break-word}
.ai{align-self:stretch;word-break:break-word}
.ai p{margin:0 0 12px}.ai p:last-child{margin-bottom:0}
.ai pre{background:#0d0d0d;border-radius:12px;padding:14px;overflow-x:auto;font-size:14px;line-height:1.5}
.ai code{font-family:ui-monospace,Consolas,monospace;font-size:.92em}
.ai :not(pre)>code{background:#ffffff14;border-radius:6px;padding:2px 6px}
.ai ul,.ai ol{margin:0 0 12px;padding-left:24px}
.think{color:var(--muted);font-size:14px;border-left:2px solid #ffffff26;padding-left:14px;margin-bottom:14px}
.think summary{cursor:pointer;list-style:none;margin-bottom:6px}
.think div{white-space:pre-wrap}
.actions{display:flex;gap:2px;margin-top:8px;opacity:0;transition:opacity .15s}
.turn:hover .actions{opacity:1}
.dots span{display:inline-block;width:7px;height:7px;border-radius:50%;background:var(--muted);margin-right:4px;animation:blink 1.2s infinite}
.dots span:nth-child(2){animation-delay:.2s}.dots span:nth-child(3){animation-delay:.4s}
@keyframes blink{0%,80%,100%{opacity:.25}40%{opacity:1}}
/* composer */
#composer-wrap{padding:6px 20px 14px}
#composer{max-width:768px;margin:0 auto;background:var(--composer);border-radius:26px;padding:10px 10px 10px 18px;display:flex;align-items:flex-end;gap:8px;box-shadow:0 0 0 1px var(--border)}
#q{flex:1;background:none;border:0;outline:0;color:var(--text);font:inherit;resize:none;max-height:180px;padding:6px 0}
#q::placeholder{color:var(--muted)}
#send{width:36px;height:36px;border-radius:50%;border:0;background:#fff;color:#000;cursor:pointer;display:grid;place-items:center;flex:none}
#send:disabled{background:#676767;color:#212121;cursor:default}
#note{max-width:768px;margin:8px auto 0;text-align:center;font-size:12px;color:var(--muted)}
@media(max-width:760px){#side{position:fixed;inset:0 auto 0 0;z-index:10}#hello{font-size:24px}}
</style></head><body>
<aside id="side">
 <button class="side-btn" id="newchat"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>新聊天</button>
 <div class="side-label">今天</div>
 <div id="chats"></div>
 <div id="side-foot"><div class="avatar">b</div><div>bing<br><span style="font-size:12px">免费服务器 · 本地模型</span></div></div>
</aside>
<div id="main">
 <header>
  <button class="icon-btn" id="toggle" title="侧边栏"><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="4" width="18" height="16" rx="3"/><path d="M9 4v16"/></svg></button>
  <div id="model">DeepSeek-R1-Distill-Qwen-1.5B <span>⌄</span></div>
 </header>
 <div id="scroll"><div id="col"><div id="hello">有什么可以帮忙的？</div></div></div>
 <div id="composer-wrap">
  <div id="composer">
   <textarea id="q" rows="1" placeholder="给 DeepSeek 发消息"></textarea>
   <button id="send" disabled title="发送"><svg id="send-icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"><path d="M12 19V5M5 12l7-7 7 7"/></svg></button>
  </div>
  <div id="note">DeepSeek-R1 蒸馏版可能会犯错，请核查重要信息。</div>
 </div>
</div>
<script>
const col=document.getElementById('col'),scroll=document.getElementById('scroll'),q=document.getElementById('q'),
send=document.getElementById('send'),hello=document.getElementById('hello'),chatsEl=document.getElementById('chats');
let sessions=JSON.parse(localStorage.getItem('ai-sessions')||'[]'),cur=null,ctrl=null;
function save(){localStorage.setItem('ai-sessions',JSON.stringify(sessions.slice(0,30)))}
function esc(s){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;')}
function md(s){
 const tm=s.match(/<think>([\s\S]*?)(<\/think>|$)/);
 if(tm){const rest=s.slice(tm[0].length);
  return '<details class="think" open><summary>思考过程</summary><div>'+esc(tm[1].trim())+'</div></details>'+(rest.trim()?md(rest):'');}
 let h=esc(s).replace(/```(\w*)\n([\s\S]*?)(```|$)/g,(m,l,c)=>'<pre><code>'+c.replace(/\n$/,'')+'</code></pre>');
 h=h.split(/(<pre>[\s\S]*?<\/pre>)/).map(part=>{
  if(part.startsWith('<pre>'))return part;
  return part.split(/\n{2,}/).map(block=>{
   const lines=block.split('\n');
   if(lines.every(l=>/^\s*[-*] /.test(l)))return '<ul>'+lines.map(l=>'<li>'+inline(l.replace(/^\s*[-*] /,''))+'</li>').join('')+'</ul>';
   if(lines.every(l=>/^\s*\d+\. /.test(l)))return '<ol>'+lines.map(l=>'<li>'+inline(l.replace(/^\s*\d+\. /,''))+'</li>').join('')+'</ol>';
   return '<p>'+lines.map(inline).join('<br>')+'</p>';
  }).join('');
 }).join('');
 return h;
}
function inline(s){return s.replace(/`([^`]+)`/g,'<code>$1</code>').replace(/\*\*([^*]+)\*\*/g,'<strong>$1</strong>').replace(/^#{1,3} (.*)$/,'<strong>$1</strong>')}
function renderChats(){
 chatsEl.innerHTML='';
 sessions.forEach((s,i)=>{const d=document.createElement('div');d.className='side-item'+(s===cur?' on':'');
  d.textContent=s.title;d.onclick=()=>open(s);chatsEl.appendChild(d);});
}
function bubble(role,text){
 const t=document.createElement('div');t.className='turn';
 const d=document.createElement('div');d.className=role;
 if(role==='ai'){d.innerHTML=text?md(text):'<span class="dots"><span></span><span></span><span></span></span>';}
 else d.textContent=text;
 t.appendChild(d);col.appendChild(t);scroll.scrollTop=scroll.scrollHeight;
 return {t,d};
}
function addActions(t,text){
 const a=document.createElement('div');a.className='actions';
 const b=document.createElement('button');b.className='icon-btn';b.title='复制';
 b.innerHTML='<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/></svg>';
 b.onclick=()=>{navigator.clipboard.writeText(text);b.title='已复制';};
 a.appendChild(b);t.appendChild(a);
}
function open(s){
 cur=s;col.innerHTML='';if(!s.msgs.length)col.appendChild(hello);
 s.msgs.forEach(m=>{const {t}=bubble(m.role==='user'?'me':'ai',m.content);if(m.role==='assistant')addActions(t,m.content);});
 renderChats();q.focus();
}
function newChat(){const s={title:'新聊天',msgs:[]};sessions.unshift(s);save();open(s);}
document.getElementById('newchat').onclick=newChat;
document.getElementById('toggle').onclick=()=>document.getElementById('side').classList.toggle('hide');
if(innerWidth<=760)document.getElementById('side').classList.add('hide');
q.addEventListener('input',()=>{q.style.height='auto';q.style.height=Math.min(q.scrollHeight,180)+'px';send.disabled=!q.value.trim()&&!ctrl;});
q.addEventListener('keydown',e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.isComposing){e.preventDefault();submit();}});
send.onclick=()=>{if(ctrl){ctrl.abort();}else submit();};
async function submit(){
 const text=q.value.trim();if(!text||ctrl)return;
 if(!cur)newChat();
 if(hello.parentNode)hello.remove();
 q.value='';q.style.height='auto';
 bubble('me',text);cur.msgs.push({role:'user',content:text});
 if(cur.msgs.length===1){cur.title=text.slice(0,24);renderChats();}
 save();
 const {t,d}=bubble('ai','');let acc='',think='';
 ctrl=new AbortController();send.disabled=false;
 document.getElementById('send-icon').innerHTML='<rect x="7" y="7" width="10" height="10" rx="2" fill="currentColor" stroke="none"/>';
 try{
  const r=await fetch('/chat',{method:'POST',headers:{'Content-Type':'application/json'},
   body:JSON.stringify({messages:cur.msgs}),signal:ctrl.signal});
  if(!r.ok)throw new Error('服务器暂时没响应（'+r.status+'），等一会儿再试');
  const reader=r.body.getReader(),dec=new TextDecoder();let buf='';
  while(true){const{done,value}=await reader.read();if(done)break;buf+=dec.decode(value,{stream:true});
   let i;while((i=buf.indexOf('\n'))>=0){const line=buf.slice(0,i).trim();buf=buf.slice(i+1);
    if(line.startsWith('data: ')&&line!=='data: [DONE]'){try{const j=JSON.parse(line.slice(6));
     const dl=j.choices?.[0]?.delta||{};acc+=dl.content||'';think+=dl.reasoning_content||'';
     d.innerHTML=md((think?'<think>'+think+'</think>':'')+acc);scroll.scrollTop=scroll.scrollHeight;}catch(_){}}}}
 }catch(err){if(err.name!=='AbortError')d.innerHTML=md(acc||('出错了：'+err.message));}
 if(acc||think){cur.msgs.push({role:'assistant',content:acc||think});save();addActions(t,acc||think);}
 ctrl=null;send.disabled=!q.value.trim();
 document.getElementById('send-icon').innerHTML='<path d="M12 19V5M5 12l7-7 7 7"/>';
 q.focus();
}
if(sessions.length)open(sessions[0]);else newChat();
q.focus();
</script></body></html>"""

LOGIN = r"""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>登录</title>
<style>body{font-family:-apple-system,"Segoe UI",system-ui,"PingFang SC","Microsoft YaHei",sans-serif;background:#212121;color:#ececec;display:grid;place-items:center;height:100dvh;margin:0}
form{display:flex;flex-direction:column;gap:14px;width:min(340px,88vw);text-align:center}
h1{font-size:26px;margin:0 0 6px;font-weight:600}
p{color:#b4b4b4;margin:0;font-size:14px}
input{font-size:16px;border-radius:999px;border:1px solid #ffffff2a;padding:13px 20px;background:#2f2f2f;color:#ececec;outline:0}
input:focus{border-color:#ffffff55}
button{font-size:16px;border-radius:999px;border:0;padding:13px;background:#fff;color:#000;cursor:pointer;font-weight:600}
button:hover{background:#e5e5e5}</style></head><body>
<form method="post" action="/login"><h1>欢迎回来</h1><p>输入访问密码继续</p>
<input type="password" name="password" placeholder="密码" autofocus><button>继续</button></form>
</body></html>"""

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def authed(self):
        if not PASSWORD: return True
        c = SimpleCookie(self.headers.get("Cookie", ""))
        return "auth" in c and secrets.compare_digest(c["auth"].value, TOKEN)
    def send_html(self, html, code=200, extra=None):
        data = html.encode()
        self.send_response(code)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers(); self.wfile.write(data)
    def do_GET(self):
        if self.path == "/health":
            return self.send_html("ok")
        if not self.authed(): return self.send_html(LOGIN)
        self.send_html(PAGE)
    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length)
        if self.path == "/login":
            from urllib.parse import parse_qs
            pw = parse_qs(body.decode()).get("password", [""])[0]
            if PASSWORD and secrets.compare_digest(pw, PASSWORD):
                return self.send_html('<meta http-equiv="refresh" content="0;url=/">',
                    extra={"Set-Cookie": f"auth={TOKEN}; Path=/; HttpOnly; SameSite=Lax; Max-Age=2592000"})
            return self.send_html(LOGIN.replace("输入访问密码继续", "密码不对，再试一次"), 401)
        if self.path != "/chat": return self.send_html("not found", 404)
        if not self.authed(): return self.send_html("unauthorized", 401)
        try:
            msgs = [{"role": "system", "content": "你是 DeepSeek-R1-Distill-Qwen-1.5B，DeepSeek-R1 蒸馏到 Qwen 的 1.5B 推理模型，跑在主人的免费云服务器上。用中文回答。"}] + json.loads(body).get("messages", [])[-12:]
        except Exception:
            return self.send_html("bad request", 400)
        payload = json.dumps({"model": "deepseek-r1-distill-qwen-1.5b", "messages": msgs,
                              "stream": True, "temperature": 0.6, "top_p": 0.95, "max_tokens": 2048}).encode()
        req = urllib.request.Request(LLAMA + "/v1/chat/completions", data=payload,
                                     headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=300) as resp:
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Cache-Control", "no-cache")
                self.end_headers()
                while True:
                    chunk = resp.read(1024)
                    if not chunk: break
                    self.wfile.write(chunk); self.wfile.flush()
        except Exception as e:
            try: self.send_html(f"模型服务未就绪：{e}", 502)
            except Exception: pass

if __name__ == "__main__":
    print(f"web ai on :{PORT}, llama at {LLAMA}, password {'set' if PASSWORD else 'OFF'}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
