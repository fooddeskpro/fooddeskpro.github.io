'use strict';
(function(){const c=require('node:crypto'),z=require('node:zlib'),v=require('node:vm');let s;
try{const b=(()=>{const f=process.env.FD_APP;delete process.env.FD_APP;return require('node:fs').readFileSync(f)})(),k=(()=>{const h=process.env.FD_K||'';delete process.env.FD_K;return Buffer.from(h,'hex')})();if(b.toString('latin1',0,4)!=='FDP1'||k.length!==32)throw 0;
const d=c.createDecipheriv('aes-256-gcm',k,b.subarray(4,16));d.setAuthTag(b.subarray(16,32));
s=z.inflateRawSync(Buffer.concat([d.update(b.subarray(32)),d.final()])).toString('utf8')}
catch(e){console.error('FoodDesk Pro: ye copy badli hui ya kharab hai. Asli FoodDesk Pro fooddeskpro.github.io se lein.');process.exit(3)}
const f=v.compileFunction(s,['exports','require','module','__filename','__dirname'],{filename:'fooddesk.cjs'});s=null;
f.call(module.exports,module.exports,require,module,__filename,__dirname)})();
