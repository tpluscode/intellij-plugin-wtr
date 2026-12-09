import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';

const configPath = process.env.WTR_CONFIG_PATH;
if (!configPath) throw new Error('WTR_CONFIG_PATH is required.');

console.log = (...values) => console.error(...values);
console.info = (...values) => console.error(...values);

const configModule = await import(pathToFileURL(configPath).href);
const config = configModule.default;
if (!config || typeof config !== 'object' || Array.isArray(config)) {
  throw new Error('WTR group discovery requires a config with a default-exported object.');
}

const names = [];
const hasConfiguredFiles = typeof config.files === 'string'
  ? config.files.length > 0
  : Array.isArray(config.files) && config.files.length > 0;
if (hasConfiguredFiles) {
  names.push('default');
}

const groups = config.groups == null ? [] : Array.isArray(config.groups) ? config.groups : [config.groups];
if (!Array.isArray(config.groups) && config.groups != null && typeof config.groups !== 'string') {
  throw new Error('WTR groups must be an array of group objects or config-file patterns.');
}
const groupPatterns = groups.filter(group => typeof group === 'string');
for (const group of groups) {
  if (typeof group === 'string') continue;
  if (!group || typeof group !== 'object' || typeof group.name !== 'string' || group.name.length === 0) {
    throw new Error('Each inline WTR group must have a non-empty name.');
  }
  if (typeof group.name === 'string') {
    names.push(group.name);
  }
}

if (groupPatterns.length > 0) {
  const requireFromConfig = createRequire(configPath);
  let globbyPath;
  try {
    globbyPath = requireFromConfig.resolve('globby');
  } catch (configResolutionError) {
    const runnerPath = process.env.WTR_RUNNER_PATH;
    if (!runnerPath) throw configResolutionError;
    globbyPath = createRequire(runnerPath).resolve('globby');
  }
  const globbyModule = await import(pathToFileURL(globbyPath).href);
  const globber = globbyModule.globbySync
    ?? globbyModule.default?.sync
    ?? globbyModule.sync;
  const asyncGlobber = globbyModule.globby;
  for (const pattern of groupPatterns) {
    const files = typeof globber === 'function'
      ? globber(pattern, { absolute: true, cwd: process.cwd() })
      : typeof asyncGlobber === 'function'
        ? await asyncGlobber(pattern, { absolute: true, cwd: process.cwd() })
        : null;
    if (!files) throw new Error('The installed globby package does not expose a supported glob API.');
    for (const groupPath of files) {
      const groupModule = await import(pathToFileURL(groupPath).href);
      const groupConfig = groupModule.default;
      if (!groupConfig || typeof groupConfig !== 'object' || Array.isArray(groupConfig)) {
        throw new Error(`Group config must export an object: ${groupPath}`);
      }
      names.push(typeof groupConfig.name === 'string' ? groupConfig.name : groupPath);
    }
  }
}

const encodedNames = [...new Set(names)].map(name => Buffer.from(name).toString('base64url'));
process.stdout.write(`__WTR_GROUPS__${encodedNames.join(',')}\n`);