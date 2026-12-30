#!/usr/bin/env node
// Añade ?v=<hash> a CSS/JS locales de la academia para evitar caché obsoleta en GitHub Pages.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const academy = path.join(root, 'src/main/resources/static/academy');
const indexFile = path.join(academy, 'index.html');
const assetPattern = /(src|href)="(?!https?:|mailto:|data:|#)([^"?]+\.(?:js|css))(?:\?[^"]*)?"/g;

function stamp(source) {
  return source.replace(assetPattern, (match, attribute, relativePath) => {
    const file = path.join(academy, relativePath);
    if (!fs.existsSync(file)) {
      throw new Error(`activo local inexistente: ${relativePath}`);
    }
    const hash = crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex').slice(0, 10);
    return `${attribute}="${relativePath}?v=${hash}"`;
  });
}

const original = fs.readFileSync(indexFile, 'utf8');
const stamped = stamp(original);
if (stamped !== original) {
  fs.writeFileSync(indexFile, stamped);
}
console.log(`Academia versionada: ${[...stamped.matchAll(assetPattern)].length} activos con hash.`);
