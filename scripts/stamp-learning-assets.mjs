#!/usr/bin/env node
// Añade ?v=<hash> a CSS/JS locales de la ruta interactiva para evitar caché obsoleta en GitHub Pages.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const learning = path.join(root, 'src/main/resources/static/learn');
const indexFile = path.join(learning, 'index.html');
const assetPattern = /(src|href)="(?!https?:|mailto:|data:|#)([^"?]+\.(?:js|css))(?:\?[^"]*)?"/g;

function stamp(source) {
  return source.replace(assetPattern, (match, attribute, relativePath) => {
    const file = path.join(learning, relativePath);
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
console.log(`Ruta interactiva versionada: ${[...stamped.matchAll(assetPattern)].length} activos con hash.`);
