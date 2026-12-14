// Requirement -> code / test trace from the "req:" tags (Skill 06 deliverable). Usage: node tools/trace-requirements.mjs [repoRoot]
import fs from 'node:fs'; import path from 'node:path';
const root = process.argv[2] ?? process.cwd();
const matrix = fs.readFileSync(path.join(root, 'docs/requirements/requirements-matrix.csv'), 'utf8').trim().split(/\r?\n/);
const parse = l => { const o=[]; let c='',q=false; for (const ch of l) { if (ch=='"') q=!q; else if (ch==','&&!q){o.push(c);c='';} else c+=ch; } o.push(c); return o; };
const head = parse(matrix[0]); const rows = matrix.slice(1).map(l => Object.fromEntries(parse(l).map((v,i)=>[head[i],v])));
const ids = new Set(rows.map(r => r.req_id));
const walk = (d, out=[]) => { for (const e of fs.readdirSync(d,{withFileTypes:true})) { if (['node_modules','.next','target','coverage'].includes(e.name)) continue; const p=path.join(d,e.name); if (e.isDirectory()) walk(p,out); else if (/\.(java|tsx?|sql|ya?ml|js|tpl)$/.test(e.name)) out.push(p);} return out; };
const files = [...walk(path.join(root,'src/backend/src')), ...walk(path.join(root,'src/frontend/src')), ...walk(path.join(root,'src/frontend/e2e')), ...walk(path.join(root,'src/infra')), ...walk(path.join(root,'.github/workflows'))];
const code = new Map(), test = new Map();
// a tag may name a range like FR-ATT-001..004 or a family like FR-AUTH-*
// FR-ATT-001..004 / FR-ATT-001–004 is a range; FR-STU-006/007 and API-TRF-05/07/08 list more numbers of the same prefix
const expand = tok => { const r = tok.match(/^([A-Z]+(?:-[A-Z]+)+)-(\d{2,3})(?:\.\.|–)(\d{2,3})$/); if (r) { const out=[]; for (let i=+r[2]; i<=+r[3]; i++) out.push(`${r[1]}-${String(i).padStart(r[2].length,'0')}`); return out; } const l = tok.match(/^([A-Z]+(?:-[A-Z]+)+)-(\d{2,3}(?:\/\d{2,3})+)$/); if (l) return l[2].split('/').map(n => `${l[1]}-${n}`); return [tok]; };
for (const f of files) {
  const rel = path.relative(root, f).split(path.sep).join('/');
  const isTest = /(\/test\/|\.test\.|\/e2e\/|Test\.java$)/.test(rel);
  for (const line of fs.readFileSync(f,'utf8').split('\n')) {
    const i = line.indexOf('req:'); if (i < 0) continue;
    for (const raw of line.slice(i+4).match(/[A-Z]+(?:-[A-Z0-9]+)+(?:(?:\.\.|–)\d{2,3}|(?:\/\d{2,3})+)?/g) ?? []) for (const id of expand(raw)) {
      if (!ids.has(id)) continue; const m = isTest ? test : code; if (!m.has(id)) m.set(id,new Set()); m.get(id).add(rel);
    }
  }
}
const q = s => /[",]/.test(s) ? `"${s.replace(/"/g,'""')}"` : s;
const out = ['req_id,type,title,priority,status,code_files,test_files,code_refs,test_refs'];
let noCode=0, noTest=0;
for (const r of rows) { const c=[...(code.get(r.req_id)??[])].sort(), t=[...(test.get(r.req_id)??[])].sort(); if(!c.length) noCode++; if(!t.length) noTest++;
  out.push([r.req_id,r.type,r.title,r.priority,r.status,c.length,t.length,c.join(' '),t.join(' ')].map(String).map(q).join(',')); }
fs.writeFileSync(path.join(root,'deliverables/04-implementation/requirements-code-trace.csv'), out.join('\n')+'\n');
console.log(JSON.stringify({requirements: rows.length, withoutCodeTag: noCode, withoutTestTag: noTest,
  missingCode: rows.filter(r=>!code.has(r.req_id)).map(r=>r.req_id+' '+r.type+' '+r.priority), missingTest: rows.filter(r=>!test.has(r.req_id)).map(r=>r.req_id)}, null, 1));
