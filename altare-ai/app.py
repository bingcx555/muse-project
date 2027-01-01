#!/usr/bin/env python3
"""Tiny password-protected chat web UI proxying to local llama-server."""
import json, os, secrets, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from http.cookies import SimpleCookie

PASSWORD = os.environ.get("AI_PASSWORD", "")
LLAMA = os.environ.get("LLAMA_URL", "http://127.0.0.1:8081")
PORT = int(os.environ.get("WEB_PORT", "8080"))
TOKEN = secrets.token_hex(16)

PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>bing 的小 AI</title>
<style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee;display:flex;flex-direction:column;height:100dvh}
header{padding:12px 16px;background:#1c1c1e;font-weight:600}
#log{flex:1;overflow-y:auto;padding:16px;display:flex;flex-direction:column;gap:10px}
.msg{max-width:85%;padding:10px 14px;border-radius:16px;white-space:pre-wrap;word-break:break-word;line-height:1.5}
.me{align-self:flex-end;background:#0a84ff;color:#fff}
.ai{align-self:flex-start;background:#2c2c2e}
form{display:flex;gap:8px;padding:12px;background:#1c1c1e}
input,button{font-size:16px;border-radius:12px;border:1px solid #444;padding:10px 14px;background:#2c2c2e;color:#eee}
input{flex:1}button{background:#0a84ff;border:none;color:#fff;cursor:pointer}
button:disabled{opacity:.5}
</style></head><body>
<header>🤖 Qwen2.5-0.5B · 跑在我的免费服务器上</header>
<div id="log"></div>
<form id="f"><input id="q" placeholder="说点什么…" autocomplete="off"><button id="b">发送</button></form>
<script>
const log=document.getElementById('log'),q=document.getElementById('q'),b=document.getElementById('b');
let history=[{role:'system',content:'你是一个简洁友好的中文助手，回答尽量简短。'}];
function add(cls,text){const d=document.createElement('div');d.className='msg '+cls;d.textContent=text;log.appendChild(d);log.scrollTop=log.scrollHeight;return d;}
add('ai','你好，我是跑在这台小服务器上的 Qwen2.5-0.5B。脑子不大，但完全本地运行。问我点什么吧。');
document.getElementById('f').onsubmit=async e=>{
 e.preventDefault();const text=q.value.trim();if(!text)return;q.value='';b.disabled=true;
 add('me',text);history.push({role:'user',content:text});
 const out=add('ai','思考中…');let acc='';
 try{
  const r=await fetch('/chat',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({messages:history})});
  if(!r.ok)throw new Error('服务器暂时没响应（'+r.status+'），等一会儿刷新页面再试');
  const reader=r.body.getReader(),dec=new TextDecoder();let buf='';
  while(true){const{done,value}=await reader.read();if(done)break;buf+=dec.decode(value,{stream:true});
   let i;while((i=buf.indexOf('\\n'))>=0){const line=buf.slice(0,i).trim();buf=buf.slice(i+1);
    if(line.startsWith('data: ')&&line!=='data: [DONE]'){try{const j=JSON.parse(line.slice(6));
     const d=j.choices?.[0]?.delta?.content||'';acc+=d;out.textContent=acc;log.scrollTop=log.scrollHeight;}catch(_){}}}}
  history.push({role:'assistant',content:acc});
 }catch(err){out.textContent='出错了：'+err.message;}
 b.disabled=false;q.focus();
};
</script></body></html>"""

LOGIN = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>登录</title>
<style>body{font-family:system-ui,sans-serif;background:#111;color:#eee;display:grid;place-items:center;height:100dvh;margin:0}
form{display:flex;flex-direction:column;gap:12px;width:min(320px,85vw)}
input,button{font-size:16px;border-radius:12px;border:1px solid #444;padding:12px;background:#2c2c2e;color:#eee}
button{background:#0a84ff;border:none;color:#fff}</style></head><body>
<form method="post" action="/login"><h2>🔒 输入访问密码</h2>
<input type="password" name="password" placeholder="密码" autofocus><button>进入</button></form>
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
            return self.send_html(LOGIN.replace("输入访问密码", "密码不对，再试一次"), 401)
        if self.path != "/chat": return self.send_html("not found", 404)
        if not self.authed(): return self.send_html("unauthorized", 401)
        try:
            msgs = [{"role": "system", "content": "你是 Qwen2.5-0.5B，一个 5 亿参数的小型语言模型，跑在主人的免费云服务器上。用中文简洁回答。"}] + json.loads(body).get("messages", [])[-12:]
        except Exception:
            return self.send_html("bad request", 400)
        payload = json.dumps({"model": "qwen2.5-0.5b", "messages": msgs,
                              "stream": True, "temperature": 0.7, "max_tokens": 512}).encode()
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
