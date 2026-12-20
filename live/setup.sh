#!/usr/bin/env bash
# Sets up the live tests: a Folia server with the freshly built plugin, and a mineflayer bot that can join it.
#
#   menu/live/setup.sh            build what is needed and set everything up in $XM_DIR (default /tmp/xm-live)
#
# It needs node and npm, the java of the workspace (JAVA_HOME), and a dev server in run/folia (its Folia jar and
# libraries are copied, or XM_PAPER=<paper jar> uses that one instead; the dev server's server.properties and plugins are still used: `./gradlew :run:...` or the workspace README says how that one is made).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ws=$(cd "$here/../.." && pwd)
dir=${XM_DIR:-/tmp/xm-live}
port=${XM_PORT:-25599}
# The java of this machine; JAVA_HOME is used when it points at a JDK.
if [ ! -x "${JAVA_HOME:-}/bin/java" ]; then
  for cand in /opt/openjdk-bin-25 "$HOME"/.jdks/*25* "$HOME"/.jdks/*26* "$HOME"/.jdks/*; do
    if [ -x "$cand/bin/java" ]; then
      export JAVA_HOME="$cand"
      break
    fi
  done
fi

echo "== building the plugin and the libraries it loads at start"
(cd "$ws" && ./gradlew --offline -q :menu:paper:shadowJar :util:paper:jar :util:common:jar :util:strings:jar :util:color:jar :util:paper:generatePomFileForMavenJavaPublication :util:common:generatePomFileForMavenJavaPublication :util:strings:generatePomFileForMavenJavaPublication :util:color:generatePomFileForMavenJavaPublication)
# The newest jar: older versions may still be there from earlier builds.
plugin=$(ls -t "$ws"/build/libs/menu/xali-menu-*-paper.jar | head -1)
util_version=$(unzip -p "$plugin" loader.json | grep -o 'com.xalitoria.util:paper:[0-9.]*' | cut -d: -f3)
echo "plugin: $plugin (loads util $util_version)"

echo "== the bot"
mkdir -p "$dir/bot"
cp "$here"/bot/* "$dir/bot/"
(cd "$dir/bot" && [ -d node_modules/mineflayer ] || { npm init -y >/dev/null; npm i mineflayer >/dev/null; })
# mineflayer knows protocol 775 (26.1) but Folia 26.2 speaks 776: give the 26.1 data that number, and move 26.2's out of the way.
node - "$dir/bot/node_modules/minecraft-data/minecraft-data/data/pc" <<'JS'
const fs = require('fs'), path = require('path')
const root = process.argv[2]
const file = path.join(root, 'common/protocolVersions.json')
const all = JSON.parse(fs.readFileSync(file))
for (const v of all) {
  if (v.minecraftVersion === '26.2' && v.version === 776) v.version = 7760
  else if (v.minecraftVersion === '26.1' && v.version === 775) v.version = 776
}
fs.writeFileSync(file, JSON.stringify(all, null, 2))
const own = path.join(root, '26.1/version.json')
const version = JSON.parse(fs.readFileSync(own))
version.version = 776
fs.writeFileSync(own, JSON.stringify(version, null, 2))
JS

echo "== the server"
server="$dir/server"
mkdir -p "$server/plugins/XaliMenu/menus"
src="$ws/run/folia"
[ -d "$src" ] || { echo "no dev server in $src to copy the Folia jar from" >&2; exit 1; }
rm -f "$server"/folia-*.jar "$server"/paper-*.jar
if [ -n "${XM_PAPER:-}" ]; then
  # A Paper jar instead (for plugins that don't run on Folia): it fetches its own libraries on the first start.
  cp "$XM_PAPER" "$server/"
else
  if [ -n "${XM_VERSION:-}" ]; then
    folia_jar=$(ls -v "$src"/folia-"${XM_VERSION}"*.jar 2>/dev/null | tail -1 || true)
  else
    folia_jar=$(ls -v "$src"/folia-26.*.jar "$src"/folia-*.jar 2>/dev/null | tail -1 || true)
  fi
  [ -n "$folia_jar" ] && [ -f "$folia_jar" ] || { echo "no matching Folia jar in $src (set XM_VERSION or XM_PAPER)" >&2; exit 1; }
  cp "$folia_jar" "$server/"
  for item in libraries versions cache config bukkit.yml spigot.yml; do
    [ -e "$server/$item" ] || [ ! -e "$src/$item" ] || cp -r "$src/$item" "$server"/
  done
fi
cp "$src"/server.properties "$server/server.properties"
sed -i "s/^online-mode=.*/online-mode=false/; s/^server-port=.*/server-port=$port/" "$server/server.properties"
# The dev server may sit behind Velocity; this copy is joined directly by a bot, so its forwarding is turned off.
[ -f "$server/config/paper-global.yml" ] && sed -i '/^  velocity:/,/^    enabled:/ s/enabled: true/enabled: false/' "$server/config/paper-global.yml"
echo "eula=true" > "$server/eula.txt"
rm -f "$server/plugins"/xali-menu-*-paper.jar
cp "$plugin" "$server/plugins/"
ls "$src"/plugins/PlaceholderAPI-*.jar >/dev/null && cp "$src"/plugins/PlaceholderAPI-*.jar "$server/plugins/"
# Other plugins of the dev server to try the menus with, by the start of their jar's name: XM_PLUGINS="FancyNpcs SkinsRestorer".
for name in ${XM_PLUGINS:-}; do cp "$src"/plugins/"$name"*.jar "$server/plugins/"; done
# XM_ADDON=1 also builds addon/XmDemo.java, a plugin in Java that adds an activator (bot/addon.js uses it).
if [ -n "${XM_ADDON:-}" ]; then
  # The jars of the Gradle cache the API classes of the plugin come from (the newest of each), without their sources.
  libs=$(for name in paper-api adventure-api adventure-key examination-api jspecify annotations bungeecord-chat guava; do
    find "$HOME/.gradle/caches/modules-2" -name "$name-[0-9]*.jar" ! -name '*sources*' | sort | tail -1
  done | paste -sd:)
  classes=$(mktemp -d)
  "$JAVA_HOME/bin/javac" -d "$classes" -cp "$libs:$plugin" "$here"/addon/XmDemo.java
  cp "$here"/addon/plugin.yml "$classes/"
  (cd "$classes" && "$JAVA_HOME/bin/jar" cf "$server/plugins/XmDemo.jar" .)
  rm -rf "$classes"
fi
# Compiles a Java extension source file into a jar without shading XaliMenu or Bukkit.
compile_extension() {
  local src_file="$1" out_jar="$2" extra_cp="${3:-}"
  local libs cp classes
  libs=$(for name in paper-api adventure-api adventure-key examination-api jspecify annotations bungeecord-chat guava; do
    find "$HOME/.gradle/caches/modules-2" -name "$name-[0-9]*.jar" ! -name '*sources*' | sort | tail -1
  done | paste -sd:)
  cp="$libs:$plugin${extra_cp:+:$extra_cp}"
  mkdir -p "$(dirname "$out_jar")"
  classes=$(mktemp -d)
  "$JAVA_HOME/bin/javac" -d "$classes" -cp "$cp" "$src_file"
  (cd "$classes" && "$JAVA_HOME/bin/jar" cf "$out_jar" .)
  rm -rf "$classes"
}
# XM_EXTENSION=1 also builds extension/DemoExtension.java into plugins/XaliMenu/extensions/demo.jar: an extension for PlaceholderAPI, not a plugin (bot/extension.js uses it).
if [ -n "${XM_EXTENSION:-}" ]; then
  compile_extension "$here/extension/DemoExtension.java" "$server/plugins/XaliMenu/extensions/demo.jar" "$(ls "$server"/plugins/PlaceholderAPI-*.jar | head -1)"
fi
# XM_ESSENTIALS=<EssentialsX jar> installs that jar, the newest jar of the menu-ext/essentials module (build it first with
# `scripts/xali build menu-ext --jar`) in plugins/XaliMenu/extensions, and that module's menus and bots (bot/essentials.js and
# bot/kits.js use them). Use a Folia build of EssentialsX on the Folia server.
if [ -n "${XM_ESSENTIALS:-}" ]; then
  [ -f "$XM_ESSENTIALS" ] || { echo "no such jar: $XM_ESSENTIALS" >&2; exit 1; }
  ess_module="$ws/menu-ext/essentials"
  ess_jar=$(ls "$ws"/build/libs/menu-ext/xali-menu-ext-essentials-*.jar 2>/dev/null | sort -V | tail -1)
  [ -n "$ess_jar" ] || { echo "no menu-ext/essentials jar: run scripts/xali build menu-ext --jar" >&2; exit 1; }
  cp "$XM_ESSENTIALS" "$server/plugins/"
  rm -f "$server/plugins/XaliMenu/extensions/"{essentials,kits,kitpreview,kiteditor}.jar
  cp "$ess_jar" "$server/plugins/XaliMenu/extensions/essentials.jar"
  cp "$ess_module"/live/bot/* "$dir/bot/"
fi
# XM_EDITOR=1 turns the web editor's endpoint on (port XM_EDITOR_PORT, default 8123; XM_EDITOR_PACK is the pack zip to show).
# XM_PACK_URL=<url> sets editor.pack-url, the address the pack is hosted at.
# XM_RELAY=<url> sets editor.relay.url, for /xmenu share (run the relay with `node web/relay/relay.js`).
# XM_GLYPHS=<folder> copies a glyphs folder of Nexo or Oraxen to the server, for the glyph names the editor lists.
if [ -n "${XM_EDITOR:-}${XM_RELAY:-}" ]; then
  mkdir -p "$server/plugins/XaliMenu"
  {
    printf 'editor:\n  enabled: %s\n  port: %s\n  pack: "%s"\n' "$([ -n "${XM_EDITOR:-}" ] && echo true || echo false)" "${XM_EDITOR_PORT:-8123}" "${XM_EDITOR_PACK:-}"
    [ -z "${XM_PACK_URL:-}" ] || printf '  pack-url: "%s"\n' "$XM_PACK_URL"
    [ -z "${XM_RELAY:-}" ] || printf '  relay:\n    url: "%s"\n' "$XM_RELAY"
  } > "$server/plugins/XaliMenu/config.yml"
fi
if [ -n "${XM_GLYPHS:-}" ]; then mkdir -p "$server/plugins/Nexo" && cp -r "$XM_GLYPHS" "$server/plugins/Nexo/glyphs"; fi
cp -r "$here"/menus/. "$server/plugins/XaliMenu/menus/"

# The plugin asks for util $util_version, which is only published once released; give the server the ones just built: every
# com.xalitoria.util artifact the plugin's loader.json names, and the ones their poms name in turn.
python3 - "$ws" "$plugin" "$server/libraries" <<'PY'
import json, os, re, shutil, sys, zipfile
ws, plugin_jar, libs = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(plugin_jar) as zf:
    loader = json.loads(zf.read('loader.json').decode('utf-8'))
queue = []
for dep in loader.get('dependencies', []):
    parts = dep.split(':')
    if len(parts) == 3 and parts[0] == 'com.xalitoria.util':
        queue.append((parts[1], parts[2]))
seen = set()
staged = []
while queue:
    mod, ver = queue.pop(0)
    if (mod, ver) in seen:
        continue
    seen.add((mod, ver))
    # The jars of the modules are collected in build/libs/<repository> of the workspace, not in the module's own build folder.
    jar = os.path.join(ws, 'build', 'libs', 'util', f'xali-util-{mod}-{ver}.jar')
    pom = os.path.join(ws, 'util', mod, 'build', 'publications', 'mavenJava', 'pom-default.xml')
    if not (os.path.isfile(jar) and os.path.isfile(pom)):
        sys.exit(f'no {jar} or {pom}: the workspace did not build util {mod} {ver}')
    target = os.path.join(libs, 'com', 'xalitoria', 'util', mod, ver)
    os.makedirs(target, exist_ok=True)
    shutil.copy2(jar, os.path.join(target, f'{mod}-{ver}.jar'))
    with open(pom, encoding='utf-8') as fh:
        pom_text = fh.read()
    # Only the artifact's own <version> (the first one) is renamed; the dependencies keep theirs.
    with open(os.path.join(target, f'{mod}-{ver}.pom'), 'w', encoding='utf-8') as fh:
        fh.write(re.sub(r'<version>[^<]*</version>', f'<version>{ver}</version>', pom_text, count=1))
    # Remove any negative Aether .lastUpdated markers so the staged artifact is picked up immediately.
    for fn in os.listdir(target):
        if fn.endswith('.lastUpdated'):
            os.remove(os.path.join(target, fn))
    with open(os.path.join(target, '_remote.repositories'), 'w', encoding='utf-8') as fh:
        fh.write(f'{mod}-{ver}.jar>xalitoria-releases=\n{mod}-{ver}.pom>xalitoria-releases=\n')
    staged.append(f'{mod}:{ver}')
    for m in re.finditer(r'<groupId>com\.xalitoria\.util</groupId>\s*<artifactId>([^<]+)</artifactId>\s*<version>([^<]+)</version>', pom_text):
        queue.append((m.group(1), m.group(2)))
print('staged util libraries:', ', '.join(staged))
PY
echo "done: $dir. Start the server with menu/live/server.sh start, run a bot with node $dir/bot/act.js"
