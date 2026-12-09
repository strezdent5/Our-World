const V='ow-v19',L=['./','index.html','data.bin','manifest.json','icon-192.png','icon-512.png'];
self.addEventListener('install',e=>{e.waitUntil(caches.open(V).then(c=>c.addAll(L)).then(()=>self.skipWaiting()))});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(k=>Promise.all(k.filter(x=>x!=V).map(x=>caches.delete(x)))).then(()=>self.clients.claim()))});
self.addEventListener('fetch',e=>{const u=new URL(e.request.url);if(e.request.method!='GET')return;
 if(u.origin!=location.origin&&!/fonts\.(googleapis|gstatic)\.com/.test(u.host))return;
 e.respondWith(caches.open(V).then(async c=>{
  try{const r=await fetch(e.request);if(r.ok||r.type=='opaque')c.put(e.request,r.clone());return r}
  catch(err){const hit=await c.match(e.request);if(hit)return hit;throw err}}))});
