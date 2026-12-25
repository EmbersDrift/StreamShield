"""Prepare a project-local portable OBS and authenticated loopback test connection.

No registry layer installation, user OBS profile changes, or recording is performed.
"""
import hashlib
import json
import pathlib
import secrets
import subprocess
import sys
import urllib.request
import zipfile

root = pathlib.Path(__file__).resolve().parents[1]
if sys.platform != 'win32':
    raise SystemExit('The portable OBS probe requires Windows x64.')
base = root / 'build/compat-tools'
base.mkdir(parents=True, exist_ok=True)
release = json.load(urllib.request.urlopen('https://api.github.com/repos/obsproject/obs-studio/releases/tags/33.0.1'))
asset = next(x for x in release['assets'] if x['name'].endswith('-Windows-x64.zip'))
archive = base / 'obs.zip'
if not archive.exists() or archive.stat().st_size != asset['size']:
    temp = base / 'obs.zip.partial'
    urllib.request.urlretrieve(asset['browser_download_url'], temp)
    temp.replace(archive)
if asset.get('digest'):
    with archive.open('rb') as stream:
        assert 'sha256:' + hashlib.file_digest(stream, 'sha256').hexdigest() == asset['digest']
obs = (base / 'obs').resolve()
obs.mkdir(exist_ok=True)
with zipfile.ZipFile(archive) as package:
    for name in package.namelist():
        if not (obs / name).resolve().is_relative_to(obs):
            raise ValueError('Archive entry leaves the portable OBS directory')
    package.extractall(obs)
(obs / 'portable_mode.txt').touch()
password = secrets.token_urlsafe(24)
settings = obs / 'config/obs-studio'
plugin = settings / 'plugin_config/obs-websocket'
plugin.mkdir(parents=True, exist_ok=True)
(plugin / 'config.json').write_text(json.dumps({'server_enabled': True, 'server_port': 4467,
    'auth_required': True, 'server_password': password, 'alerts_enabled': False}))
(settings / 'global.ini').write_text('[General]\nFirstRun=false\nEnableAutoUpdates=false\n')
(base / 'obs-test-auth.json').write_text(json.dumps({'password': password, 'port': 4467}))
manifest_source = obs / 'core/win-capture/data/obs-vulkan64.json'
manifest = json.loads(manifest_source.read_text())
manifest['layer']['library_path'] = str(manifest_source.parent / 'graphics-hook64.dll')
layers = base / 'vulkan-layers'
layers.mkdir(exist_ok=True)
(layers / 'obs-vulkan64.json').write_text(json.dumps(manifest))
subprocess.run([sys.executable, '-m', 'pip', 'install', '--disable-pip-version-check', '--target',
    str(base / 'python'), 'websocket-client==1.9.2', 'Pillow==13.0.0'], check=True)
startup = subprocess.STARTUPINFO()
startup.dwFlags |= subprocess.STARTF_USESHOWWINDOW
startup.wShowWindow = 0
exe = obs / 'bin/64bit/obs64.exe'
process = subprocess.Popen([str(exe), '--portable', '--multi', '--minimize-to-tray', '--disable-updater', '--disable-shutdown-check'],
    cwd=exe.parent, startupinfo=startup)
(base / 'obs-probe.pid').write_text(str(process.pid))
print('Isolated portable OBS started. Run the fixture and tools/obs_capture_probe.py; no recording is started.')
