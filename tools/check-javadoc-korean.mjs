// req: MN-07, HARNESS-PROCESS-STANDARD §5.3
// Every public class, record, enum, interface, method and constructor of the backend has a Javadoc block with a
// Korean line (Hangul U+AC00–U+D7A3) and an English line. This script reports the public declarations whose Javadoc
// has no Hangul character, or which have no Javadoc at all, as "path:line declaration", and exits 1 if there are any.
//
// Not checked: record components, enum constants, fields, and methods annotated @Override (they inherit the
// documentation of the method they override). Members of interfaces and annotation types count as public unless
// they are private. Members of anonymous classes and local classes are not checked.
//
// Usage: node tools/check-javadoc-korean.mjs [source root]   (default: src/backend/src/main/java)
// Plain Node 22+, no dependencies.

import { readdirSync, readFileSync } from 'node:fs';
import { join, relative, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const sourceRoot = resolve(repoRoot, process.argv[2] ?? 'src/backend/src/main/java');
const HANGUL = /[가-힣]/;
const TYPE_KEYWORD = /(^|\s)(class|interface|enum|record|@interface)\s/;

/** All .java files below a directory, sorted for a stable report. */
function javaFiles(dir) {
  const out = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) out.push(...javaFiles(path));
    else if (entry.name.endsWith('.java')) out.push(path);
  }
  return out.sort();
}

/** Removes leading annotations (with balanced arguments) from a declaration; returns [annotations, rest]. */
function splitAnnotations(text) {
  const annotations = [];
  let s = text.trimStart();
  while (s.startsWith('@') && !s.startsWith('@interface')) {
    const name = /^@[\w.]+/.exec(s)[0];
    let i = name.length;
    while (s[i] === ' ' || s[i] === '\n') i++;
    if (s[i] === '(') {
      let depth = 0;
      for (; i < s.length; i++) {
        if (s[i] === '(') depth++;
        else if (s[i] === ')' && --depth === 0) { i++; break; }
      }
    } else {
      i = name.length;
    }
    annotations.push(name);
    s = s.slice(i).trimStart();
  }
  return [annotations, s];
}

/**
 * Scans one file. Comments and string/char literals are skipped (Javadoc blocks are remembered); code is cut into
 * member declarations at ';', '{' and '}' of type bodies, so a declaration spread over several lines is one unit.
 */
function check(file) {
  const src = readFileSync(file, 'utf8');
  const findings = [];
  // stack of open blocks: 'type' (class body), 'iface' (interface / annotation body), 'other' (method, initializer,
  // anonymous class, array initializer ...). Declarations are only looked for directly in 'type' and 'iface' bodies.
  const stack = [];
  let stmt = '';          // code of the current member declaration (literals replaced by "")
  let stmtLines = [];     // line number of each character of stmt
  let javadoc = null;     // text of the last Javadoc block since the previous declaration ended
  let line = 1;
  let parens = 0;         // '{' inside '(...)' (lambdas in annotation arguments) never opens a member

  const memberLevel = () => stack.length === 0 || stack.at(-1) !== 'other';
  const add = (ch) => { stmt += ch; stmtLines.push(line); };
  const reset = () => { stmt = ''; stmtLines = []; javadoc = null; parens = 0; };

  function finish(terminator) {
    const [annotations, rest] = splitAnnotations(stmt);
    const offset = stmt.length - rest.length;
    const decl = rest.replace(/\s+/g, ' ').trim();
    const declLine = stmtLines[offset + (rest.length - rest.trimStart().length)] ?? line;
    const inInterface = stack.at(-1) === 'iface';
    const isType = TYPE_KEYWORD.test(' ' + decl + ' ') && !/(^|\s)new\s/.test(decl) && !decl.includes('=');
    const head = decl.split('(')[0];
    const isMethod = !isType && decl.includes('(') && !head.includes('=');
    // compact canonical constructor of a record: "public Name {"
    const isCompact = !isType && !isMethod && terminator === '{' && /^public\s+[A-Z]\w*$/.test(decl);
    const modifiers = head.split(/[\s<]/);
    const isPublic = modifiers.includes('public') || (inInterface && !modifiers.includes('private'));
    const kind = isType ? (decl.includes('@interface') || /(^|\s)interface\s/.test(' ' + decl + ' ') ? 'iface' : 'type') : 'other';
    if (isPublic && (isType || isMethod || isCompact) && !annotations.includes('@Override')
        && !annotations.includes('@java.lang.Override')) {
      if (javadoc === null || !HANGUL.test(javadoc)) {
        const shown = decl.length > 110 ? decl.slice(0, 107) + '...' : decl;
        findings.push(`${relative(repoRoot, file).replaceAll('\\', '/')}:${declLine} ${shown}${javadoc === null ? '  [no Javadoc]' : ''}`);
      }
    }
    return kind;
  }

  for (let i = 0; i < src.length; i++) {
    const c = src[i];
    const next = src[i + 1];
    if (c === '\n') { line++; if (memberLevel() && stmt) add(' '); continue; }
    // comments
    if (c === '/' && next === '/') {
      while (i < src.length && src[i] !== '\n') i++;
      i--;
      continue;
    }
    if (c === '/' && next === '*') {
      const end = src.indexOf('*/', i + 2);
      const text = src.slice(i, end + 2);
      if (text.startsWith('/**') && text !== '/**/' && memberLevel()) javadoc = text;
      line += (text.match(/\n/g) ?? []).length;
      i = end + 1;
      continue;
    }
    // literals: text blocks, strings, chars
    if (c === '"' && next === '"' && src[i + 2] === '"') {
      const end = src.indexOf('"""', i + 3);
      line += (src.slice(i, end).match(/\n/g) ?? []).length;
      i = end + 2;
      if (memberLevel()) { add('"'); add('"'); }
      continue;
    }
    if (c === '"' || c === "'") {
      let j = i + 1;
      while (src[j] !== c) j += src[j] === '\\' ? 2 : 1;
      i = j;
      if (memberLevel()) { add(c); add(c); }
      continue;
    }
    if (!memberLevel()) {
      if (c === '{') stack.push('other');
      else if (c === '}') { stack.pop(); if (memberLevel()) reset(); }
      continue;
    }
    // member level: top of file or directly inside a class / interface body
    if (c === '(') parens++;
    if (c === ')') parens--;
    if (c === '{' && parens === 0) {
      stack.push(finish('{'));
      reset();
    } else if (c === ';' && parens === 0) {
      finish(';');
      reset();
    } else if (c === '}' && parens === 0) {
      stack.pop();
      reset();
    } else if (/\s/.test(c)) {
      if (stmt) add(' ');
    } else {
      add(c);
    }
  }
  return findings;
}

const findings = javaFiles(sourceRoot).flatMap(check);
for (const f of findings) console.log(f);
if (findings.length > 0) {
  console.log(`\n${findings.length} public declaration(s) without a Korean line in their Javadoc (HARNESS-PROCESS-STANDARD §5.3).`);
  process.exit(1);
}
console.log('Korean + English Javadoc: every public declaration has a Korean line.');
