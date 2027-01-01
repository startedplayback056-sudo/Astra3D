const fs = require('node:fs');
const path = require('node:path');
const validator = require('gltf-validator');

async function main() {
  const file = process.argv[2];
  if (!file || !fs.existsSync(file)) {
    throw new Error('Usage: node scripts/validate-glb.cjs <asset.glb>');
  }
  const bytes = new Uint8Array(fs.readFileSync(file));
  const report = await validator.validateBytes(bytes, {
    uri: path.basename(file),
    format: 'glb',
    maxIssues: 1000,
  });
  const issues = report.issues || {};
  console.log(`glTF validation: ${issues.numErrors || 0} errors, ${issues.numWarnings || 0} warnings, ${issues.numInfos || 0} infos`);
  if ((issues.numErrors || 0) > 0) {
    for (const message of (issues.messages || []).filter((entry) => entry.severity === 0)) {
      console.error(`${message.code}: ${message.message}`);
    }
    process.exitCode = 1;
  }
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
