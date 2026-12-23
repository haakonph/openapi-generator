// Run from the repository root against GeneratorInventoryTest's retained samples.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { TraceMap, decodedMappings, originalPositionFor } = require('@jridgewell/trace-mapping');

const root = process.argv[2];
const spec = path.resolve('modules/openapi-generator/src/test/resources/sourcemap/pets.yaml');
const input = fs.readFileSync(spec, 'utf8').split(/\r?\n/);
const targets = new Map([
  ['Pet', [32, 4]], ['Owner', [37, 4]], ['Pet.pet-id', [35, 8]], ['Owner.pet-id', [40, 8]],
  ['listPets', [10, 19]], ['listOwners', [21, 19]], ['getPets', [9, 4]], ['getOwners', [20, 4]]
]);
const expectations = new Map(fs.readFileSync('bin/source-maps/expected.tsv', 'utf8').trim().split(/\r?\n/)
  .slice(1).map(row => row.split('\t')));
let mapCount = 0;
let queries = 0;
let unmapped = 0;
let failures = 0;
const read = file => fs.readFileSync(file, 'utf8');
const samples = fs.readdirSync(root).sort();
assert(samples.length > 0);
for (const sample of samples) {
  const dir = path.join(root, sample);
  const found = new Set();
  let files = 0;
  let hits = 0;
  for (const file of fs.readdirSync(dir, { recursive: true }).filter(f => f.endsWith('.map')).sort()) {
    const filename = path.join(dir, file);
    const raw = JSON.parse(read(filename));
    if (!raw.x_openapi_generator) continue;
    assert.equal(raw.version, 3);
    assert.equal(raw.file, path.basename(file, '.map'));
    assert(!raw.sourcesContent);
    const lines = read(filename.slice(0, -4)).split(/\r\n|[\n\r\u2028\u2029]/);
    const map = new TraceMap(raw);
    assert(raw.sources.length > 0 && raw.mappings.length > 0, filename);
    for (const source of raw.sources) {
      assert.equal(path.resolve(path.dirname(filename), decodeURIComponent(source)), spec, filename);
    }
    files++;
    mapCount++;
    decodedMappings(map).forEach((segments, row) => {
      segments.forEach((segment, i) => {
        const start = segment[0];
        assert(row < lines.length && start <= lines[row].length, filename);
        if (segment.length === 1) {
          const gap = originalPositionFor(map, { line: row + 1, column: start });
          assert.equal(gap.source, null, filename);
          unmapped++;
          return;
        }
        const end = segments[i + 1]?.[0] ?? lines[row].length;
        const token = lines[row].slice(start, end);
        assert(token.length, filename);
        const pos = originalPositionFor(map, { line: row + 1, column: Math.floor((start + end) / 2) });
        assert(pos.source && input[pos.line - 1]?.length > pos.column, filename);
        queries++;
        for (const [key, [line, column]] of targets) {
          if (pos.line !== line || pos.column !== column) continue;
          const original = key.startsWith('get') ? 'get' : key.split('.').at(-1);
          assert.equal(pos.name, original, filename);
          assert(input[line - 1].startsWith(original, column), filename);
          const norm = token.toLowerCase().replace(/[^a-z]/g, '').replace('minus', '');
          if (norm.includes(original.toLowerCase().replace('-', ''))) {
            found.add(key);
            found.add(key + ':' + path.extname(raw.file));
            hits++;
            if (key.endsWith('pet-id')) {
              const stem = path.basename(file).toLowerCase().split('.')[0];
              if (['pet', 'owner', 'model_pet', 'model_owner'].includes(stem)) {
                assert(stem.endsWith(key.split('.')[0].toLowerCase()), filename);
              }
            }
          }
        }
      });
    });
  }
  const wanted = expectations.get(sample)?.split(',') ?? [];
  const missing = wanted.filter(key => !found.has(key));
  if (!wanted.length || missing.length || !hits) failures++;
  console.log([sample, [...found].filter(key => key.includes(':')).sort().join(','), missing.join(','), files, hits].join('\t'));
}
assert.deepEqual(samples, [...expectations.keys()].sort(), 'Generator or library inventory changed');
console.log({ mapCount, queries, unmapped, failures });
assert(queries > 0 && unmapped > 0);
assert.equal(failures, 0, 'Missing original positions');
