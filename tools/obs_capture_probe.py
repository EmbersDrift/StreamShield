"""Capture synthetic smoke frames with an isolated portable OBS instance; never records audio/video.

Requires websocket-client and Pillow on PYTHONPATH. Credentials are read from the ignored build tree.
Usage: python tools/obs_capture_probe.py build/overlay-smoke-opengl-obs
"""
import base64
import hashlib
import io
import json
import pathlib
import sys
import time
import uuid

root = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / 'build/compat-tools/python'))
import websocket
from PIL import Image

directory = pathlib.Path(sys.argv[1]).resolve()
auth_file = root / 'build/compat-tools/obs-test-auth.json'
config = json.loads(auth_file.read_text())
socket = websocket.create_connection(f"ws://127.0.0.1:{config['port']}", timeout=10, suppress_origin=True)
hello = json.loads(socket.recv())['d']
identity = {'rpcVersion': 1, 'eventSubscriptions': 0}
if 'authentication' in hello:
    auth = hello['authentication']
    secret = base64.b64encode(hashlib.sha256((config['password'] + auth['salt']).encode()).digest()).decode()
    identity['authentication'] = base64.b64encode(hashlib.sha256((secret + auth['challenge']).encode()).digest()).decode()
socket.send(json.dumps({'op': 1, 'd': identity}))
assert json.loads(socket.recv())['op'] == 2
sequence = 0


def call(kind, data=None):
    global sequence
    sequence += 1
    key = str(sequence)
    socket.send(json.dumps({'op': 6, 'd': {'requestType': kind, 'requestId': key, 'requestData': data or {}}}))
    while True:
        response = json.loads(socket.recv())
        if response.get('op') == 7 and response['d']['requestId'] == key:
            status = response['d']['requestStatus']
            if not status['result']:
                raise RuntimeError(f"{kind}: {status.get('comment', status.get('code'))}")
            return response['d'].get('responseData', {})


def wait_file(name, timeout=120):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if (directory / name).exists():
            return
        if (directory / 'result.json').exists():
            raise RuntimeError('Smoke ended before OBS capture: ' + (directory / 'result.json').read_text())
        time.sleep(0.5)
    raise TimeoutError(name)


def capture(name, expected, timeout=35):
    end = time.monotonic() + timeout
    actual = None
    controls = set()
    consecutive = 0
    while time.monotonic() < end:
        data = call('GetSourceScreenshot', {'sourceName': source, 'imageFormat': 'png', 'imageWidth': 854, 'imageHeight': 480})
        pixels = base64.b64decode(data['imageData'].split(',', 1)[1])
        image = Image.open(io.BytesIO(pixels)).convert('RGB')
        actual = image.getpixel((image.width // 2, image.height // 2))
        if actual == expected:
            consecutive += 1
            controls.add(image.getpixel((round(7 * image.width / gui_width), round(7 * image.height / gui_height))))
            # Observe multiple fresh frames, not a cached screenshot from before a setting change.
            fresh = expected == (16, 16, 24) or {(255, 0, 0), (0, 0, 255)}.issubset(controls)
            if consecutive >= 4 and fresh:
                (directory / (name + '.png')).write_bytes(pixels)
                return {'passed': True, 'centerRgb': actual, 'consecutiveFrames': consecutive, 'animatedControlObserved': fresh}
        else:
            consecutive = 0
            controls.clear()
        time.sleep(0.25)
    raise AssertionError(f'{name}: expected {expected}, got {actual}')


report = {'obsVersion': call('GetVersion')['obsVersion'], 'captureKind': 'game_capture'}
source = 'StreamShieldGameProbe-' + uuid.uuid4().hex[:8]
try:
    for audio in call('GetInputList')['inputs']:
        try:
            call('SetInputMute', {'inputName': audio['inputName'], 'inputMuted': True})
        except RuntimeError:
            pass
    wait_file('ready.json')
    ready = json.loads((directory / 'ready.json').read_text())
    backend = ready['backend']
    gui_width, gui_height = ready.get('guiWidth', 285), ready.get('guiHeight', 160)
    report['backend'] = backend
    scene = 'StreamShieldProbe'
    if scene not in [s['sceneName'] for s in call('GetSceneList')['scenes']]:
        call('CreateScene', {'sceneName': scene})
    call('SetCurrentProgramScene', {'sceneName': scene})
    # Consecutive synthetic clients have identical window selectors. Recreate only our own
    # probe source so OBS cannot retain the previous process's hook/shared texture.
    for previous in call('GetInputList')['inputs']:
        name = previous['inputName']
        if name == 'StreamShieldGameProbe' or name.startswith('StreamShieldGameProbe-'):
            call('RemoveInput', {'inputName': name})
    call('CreateInput', {'sceneName': scene, 'inputName': source, 'inputKind': 'game_capture',
                        'inputSettings': {'capture_mode': 'window', 'capture_overlays': False}, 'sceneItemEnabled': True})
    items = call('GetInputPropertiesListPropertyItems', {'inputName': source, 'propertyName': 'window'})['propertyItems']
    candidates = [x for x in items if 'java.exe' in x.get('itemValue', '')
                  and 'StreamShield Synthetic Probe' in x.get('itemName', '')]
    assert len(candidates) == 1, 'Expected exactly one synthetic Minecraft window'
    settings = {'capture_mode': 'window', 'window': candidates[0]['itemValue'], 'priority': 1, 'capture_overlays': False}
    call('SetInputSettings', {'inputName': source, 'inputSettings': settings, 'overlay': True})
    time.sleep(2)
    report['hudCapture'] = capture('obs-hud', (16, 96, 32))
    settings['capture_overlays'] = True
    call('SetInputSettings', {'inputName': source, 'inputSettings': settings, 'overlay': True})
    time.sleep(2)
    if backend == 'OpenGL':
        report['thirdPartyOverlays'] = {'supported': False, 'requirement': 'Disable Capture third-party overlays'}
        report['expectedThirdPartyExposure'] = capture('obs-hud-third-party', (255, 0, 255))
    else:
        report['hudCaptureWithThirdPartyOverlays'] = capture('obs-hud-third-party', (16, 96, 32))
    settings['capture_overlays'] = False
    call('SetInputSettings', {'inputName': source, 'inputSettings': settings, 'overlay': True})
    time.sleep(2)
    (directory / 'continue').touch()
    wait_file('protected-ready.json', 30)
    report['configurationCapture'] = capture('obs-config-shield', (16, 16, 24))
    (directory / 'continue-private').touch()
except BaseException as error:
    report['failure'] = str(error)
    (directory / 'continue').touch()
    (directory / 'continue-private').touch()
finally:
    (directory / 'obs-result.json').write_text(json.dumps(report, indent=2))
    try:
        call('RemoveInput', {'inputName': source})
    except RuntimeError:
        pass
    socket.close()
print(json.dumps(report))
if 'failure' in report:
    raise SystemExit(1)
