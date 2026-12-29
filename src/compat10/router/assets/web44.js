// what newer page need and KitKat WebView (Chromium 30) does not have. GooglePages put this in each page of Google sign-in window
// Chromium 30 has URL object, but only for blob: new URL("https://...") is empty, then Google number page stop
(function(w){
if(w.kkUrl||!w.document)return;
w.kkUrl=Date.now();
try{if(new w.URL('http://a.b/?c=d').searchParams.get('c')==='d')return}catch(e){}
function dec(s){try{return decodeURIComponent(s.replace(/\+/g,' '))}catch(e){return s}}
function enc(s){return encodeURIComponent(s).replace(/%20/g,'+').replace(/[!'()~]/g,function(c){return '%'+c.charCodeAt(0).toString(16).toUpperCase()})}
function Params(q,url){
var l=[],i,p;
if(q instanceof Params)q=q.toString();
if(q&&typeof q==='object'){if(typeof q.length==='number')for(i=0;i<q.length;i++)l.push([String(q[i][0]),String(q[i][1])]);else for(i in q)if(Object.prototype.hasOwnProperty.call(q,i))l.push([i,String(q[i])])}
else if(q){p=String(q).replace(/^\?/,'').split('&');for(i=0;i<p.length;i++)if(p[i]){var k=p[i].indexOf('=');l.push(k<0?[dec(p[i]),'']:[dec(p[i].slice(0,k)),dec(p[i].slice(k+1))])}}
Object.defineProperty(this,'l_',{value:l,writable:true});Object.defineProperty(this,'u_',{value:url||null,writable:true})
}
var P=Params.prototype;
function changed(t){if(t.u_)t.u_.a_.search=t.toString()}
P.get=function(n){for(var i=0;i<this.l_.length;i++)if(this.l_[i][0]===String(n))return this.l_[i][1];return null};
P.getAll=function(n){return this.l_.filter(function(x){return x[0]===String(n)}).map(function(x){return x[1]})};
P.has=function(n){return this.get(n)!==null};
P.append=function(n,v){this.l_.push([String(n),String(v)]);changed(this)};
P['delete']=function(n){this.l_=this.l_.filter(function(x){return x[0]!==String(n)});changed(this)};
P.set=function(n,v){var done=false;n=String(n);v=String(v);this.l_=this.l_.filter(function(x){if(x[0]!==n)return true;if(done)return false;done=true;x[1]=v;return true});if(!done)this.l_.push([n,v]);changed(this)};
P.sort=function(){this.l_.sort(function(a,b){return a[0]<b[0]?-1:a[0]>b[0]?1:0});changed(this)};
P.forEach=function(f,t){this.l_.slice().forEach(function(x){f.call(t,x[1],x[0],this)},this)};
P.toString=function(){return this.l_.map(function(x){return enc(x[0])+'='+enc(x[1])}).join('&')};
function list(t,f){var a=t.l_.map(f),i=0,o={next:function(){return i<a.length?{value:a[i++],done:false}:{value:undefined,done:true}}};if(w.Symbol&&w.Symbol.iterator)o[w.Symbol.iterator]=function(){return o};return o}
P.entries=function(){return list(this,function(x){return [x[0],x[1]]})};
P.keys=function(){return list(this,function(x){return x[0]})};
P.values=function(){return list(this,function(x){return x[1]})};
function Url(u,base){
u=String(u).trim();
var d=w.document.implementation.createHTMLDocument(''),b=d.createElement('base'),a=d.createElement('a');
d.head.appendChild(b);d.body.appendChild(a);
if(base!==undefined){base=new Url(base).href;b.href=base}
else if(!/^[a-z][a-z0-9+.\-]*:/i.test(u))throw new TypeError('Invalid URL');
a.href=u;a.href=a.href;
if(!a.protocol||a.protocol===':'||/^(https?|wss?|ftp):$/.test(a.protocol)&&!a.hostname)throw new TypeError('Invalid URL');
Object.defineProperty(this,'a_',{value:a});
Object.defineProperty(this,'searchParams',{value:new Params(a.search,this),enumerable:true})
}
var U=Url.prototype;
function plain(n){Object.defineProperty(U,n,{enumerable:true,configurable:true,get:function(){return this.a_[n]},set:function(v){this.a_[n]=v;if(n==='search'||n==='href')this.searchParams.l_=new Params(this.a_.search).l_}})}
['href','protocol','hostname','pathname','search','hash'].forEach(plain);
function std(a){return {'http:':'80','https:':'443','ws:':'80','wss:':'443','ftp:':'21'}[a.protocol]}
Object.defineProperty(U,'port',{enumerable:true,configurable:true,get:function(){var p=this.a_.port;return !p||p==='0'||p===std(this.a_)?'':p},set:function(v){this.a_.port=v}});
Object.defineProperty(U,'host',{enumerable:true,configurable:true,get:function(){var p=this.port;return this.a_.hostname+(p?':'+p:'')},set:function(v){this.a_.host=v}});
Object.defineProperty(U,'origin',{enumerable:true,configurable:true,get:function(){return std(this.a_)?this.a_.protocol+'//'+this.host:'null'}});
Object.defineProperty(U,'username',{value:''});Object.defineProperty(U,'password',{value:''});
U.toString=U.toJSON=function(){return this.href};
var old=w.URL||w.webkitURL;
if(old){Url.createObjectURL=function(b){return old.createObjectURL(b)};Url.revokeObjectURL=function(u){old.revokeObjectURL(u)}}
w.URL=Url;w.URLSearchParams=Params;
})(window);
(function(w){
if(w.kkDom||!w.document||!w.Element)return;
w.kkDom=1;
var E=w.Element.prototype,N=w.Node.prototype;
if(!E.matches)E.matches=E.webkitMatchesSelector;
if(!E.closest)E.closest=function(s){for(var e=this;e&&e.nodeType===1;e=e.parentNode)if(e.matches(s))return e;return null};
if(!('isConnected' in N))Object.defineProperty(N,'isConnected',{configurable:true,enumerable:true,get:function(){return this===w.document||w.document.contains(this)}});
})(window);
// Google has own stand-in for Symbol, but without Symbol.for, and its main module stop there. it keep ours if ours is first, and add iterator
(function(w){
if(w.kkSymbol)return;
w.kkSymbol=1;
if(!w.Symbol){
var n=0,Sym=function(d){this.k_='kksym_'+(d===undefined?'':d)+'_'+n++;Object.defineProperty(this,'description',{value:d===undefined?d:String(d)})};
Sym.prototype.toString=function(){return this.k_};
w.Symbol=function Symbol(d){if(this instanceof w.Symbol)throw new TypeError('Symbol is not a constructor');return new Sym(d)};
}
if(!w.Symbol['for']){
var all={};
w.Symbol['for']=function(k){k='@'+k;return Object.prototype.hasOwnProperty.call(all,k)?all[k]:all[k]=w.Symbol(k.slice(1))};
w.Symbol.keyFor=function(s){for(var k in all)if(all[k]===s)return k.slice(1)};
}
if(!w.queueMicrotask)w.queueMicrotask=function(f){if(w.Promise)w.Promise.resolve().then(f)['catch'](function(e){w.setTimeout(function(){throw e},0)});else w.setTimeout(f,0)};
})(window);
// add place of error to what page script report
(function(w){
if(w.kkStack||!w.console)return;
w.kkStack=1;
var o=w.console.error;
w.console.error=function(e){o.call(w.console,e&&e.stack?'stack '+String(e.stack).replace(/https?:[^ )]*\/([^\/ )]*)/g,'$1').slice(0,1500):e)};
})(window);
