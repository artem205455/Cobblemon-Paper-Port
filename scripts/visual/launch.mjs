import { createWriteStream } from 'node:fs';
import pkg from 'minecraft-launcher-core';

const { Client } = pkg;

const address = process.env.MC_ADDRESS || '51.159.221.195:30014';
const username = process.env.MC_USER || 'VisualCheck';
const uuid = process.env.MC_UUID || 'e08bd1e3-3853-38dd-bc4a-63a5e5e4b574';
const root = process.env.MC_ROOT || '/tmp/cobblemon-visual/mc';
const logPath = process.env.MC_GAME_LOG || '/tmp/cobblemon-visual/minecraft.log';
const javaPath = process.env.JAVA_HOME ? `${process.env.JAVA_HOME}/bin/java` : 'java';

const log = createWriteStream(logPath, { flags: 'a' });

function write(line) {
  const text = `${new Date().toISOString()} ${line}\n`;
  log.write(text);
  process.stdout.write(text);
}

const launcher = new Client();

launcher.on('debug', (event) => {
  if (typeof event === 'string' && /error|fail/i.test(event)) {
    write(`[mclc:debug] ${event}`);
  }
});
launcher.on('arguments', (args) => {
  write(`MC_ARGS ${(args || []).join(' ')}`);
});
launcher.on('data', (event) => {
  write(`[mc] ${String(event).trimEnd()}`);
});
launcher.on('error', (event) => {
  write(`MC_LAUNCH_ERROR ${event?.stack || event}`);
});
launcher.on('close', (code) => {
  write(`MC_PROCESS_CLOSE ${code}`);
  process.exit(code ?? 0);
});

const options = {
  // PokeVelo runs online-mode=false, so an offline profile is enough to join.
  authorization: {
    access_token: '0',
    client_token: '0',
    uuid,
    name: username,
    user_properties: '{}',
    meta: { type: 'msa', demo: false },
  },
  root,
  version: { number: '1.21.11', type: 'release' },
  memory: { max: process.env.MC_MAX_MEMORY || '2560M', min: '512M' },
  window: { width: 960, height: 540, fullscreen: false },
  quickPlay: { type: 'multiplayer', identifier: address },
  javaPath,
  timeout: 180000,
  overrides: {
    maxSockets: 32,
    gameDirectory: root,
  },
};

write(`MC_LAUNCH_REQUEST address=${address} user=${username} root=${root} java=${javaPath}`);

try {
  const child = await launcher.launch(options);
  write(`MC_PROCESS_STARTED pid=${child?.pid ?? 'unknown'}`);
} catch (error) {
  write(`MC_LAUNCH_FAILED ${error?.stack || error}`);
  process.exit(1);
}
