const fs = require('node:fs');

const MAX_BYTES = 48 * 1024 * 1024;
const MAX_OBJECTS = 1000;

function finiteVector(value, length, label) {
  if (!Array.isArray(value) || value.length !== length) {
    throw new Error(`${label} must be an array of ${length} numbers`);
  }
  if (!value.every((item) => typeof item === 'number' && Number.isFinite(item))) {
    throw new Error(`${label} contains a non-finite or non-numeric value`);
  }
  return value;
}

function validate(file) {
  if (!file || !fs.existsSync(file)) {
    throw new Error('Usage: node scripts/validate-project.cjs <project.astra>');
  }
  const bytes = fs.readFileSync(file);
  if (bytes.byteLength > MAX_BYTES) throw new Error('Project exceeds 48 MiB');
  const project = JSON.parse(bytes.toString('utf8'));
  if (project.format !== 'astra3d-project') throw new Error('Invalid project format marker');
  if (project.schemaVersion !== 1) throw new Error('Unsupported schemaVersion');
  if (typeof project.projectName !== 'string' || !project.projectName.trim()) {
    throw new Error('projectName must be a non-empty string');
  }
  if (!Array.isArray(project.objects) || project.objects.length < 1 || project.objects.length > MAX_OBJECTS) {
    throw new Error('objects must contain 1–1000 entries');
  }
  const ids = new Set();
  for (const [index, object] of project.objects.entries()) {
    if (!Number.isInteger(object.id) || object.id < 1 || object.id > 1_000_000_000 || ids.has(object.id)) {
      throw new Error(`objects[${index}].id must be unique and in range`);
    }
    ids.add(object.id);
    if (typeof object.name !== 'string' || !object.name.trim()) throw new Error(`objects[${index}].name is invalid`);
    if (![0, 1, 2].includes(object.kind)) throw new Error(`objects[${index}].kind is unsupported`);
    const position = finiteVector(object.position, 3, `objects[${index}].position`);
    const rotation = finiteVector(object.rotationEuler, 3, `objects[${index}].rotationEuler`);
    const scale = finiteVector(object.scale, 3, `objects[${index}].scale`);
    if (position.some((n) => Math.abs(n) > 100_000)) throw new Error(`objects[${index}].position is out of range`);
    if (rotation.some((n) => Math.abs(n) > 360_000)) throw new Error(`objects[${index}].rotationEuler is out of range`);
    if (scale.some((n) => n < 0.01 || n > 100)) throw new Error(`objects[${index}].scale is out of range`);
  }
  const material = project.material || {};
  const color = finiteVector(material.baseColor, 4, 'material.baseColor');
  if (color.some((n) => n < 0 || n > 1)) throw new Error('material.baseColor values must be in [0, 1]');
  for (const field of ['metallic', 'roughness']) {
    if (typeof material[field] !== 'number' || !Number.isFinite(material[field]) || material[field] < 0 || material[field] > 1) {
      throw new Error(`material.${field} must be in [0, 1]`);
    }
  }
  if (material.baseColorTextureBase64 != null) {
    if (!['image/png', 'image/jpeg'].includes(material.baseColorTextureMimeType)) throw new Error('Texture MIME must be PNG or JPEG');
    const payload = Buffer.from(material.baseColorTextureBase64, 'base64');
    if (payload.byteLength < 1 || payload.byteLength > 32 * 1024 * 1024) throw new Error('Embedded texture must be 1 byte–32 MiB');
    const png = payload.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]));
    const jpeg = payload.subarray(0, 3).equals(Buffer.from([0xff, 0xd8, 0xff]));
    if ((material.baseColorTextureMimeType === 'image/png' && !png) || (material.baseColorTextureMimeType === 'image/jpeg' && !jpeg)) {
      throw new Error('Embedded texture bytes do not match declared MIME type');
    }
  }
  console.log(`Astra3D project valid: ${project.projectName} • ${project.objects.length} objects • schema v${project.schemaVersion}`);
}

try {
  validate(process.argv[2]);
} catch (error) {
  console.error(`Project validation failed: ${error.message}`);
  process.exitCode = 1;
}
