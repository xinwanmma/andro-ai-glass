#!/usr/bin/env python3
"""Check the binary-only SDK boundary before distributing this project."""
import hashlib
import io
import json
import re
from pathlib import Path
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
SDK = ROOT / 'app/libs/gpass_nearsome-1.0.0-obfuscated.aar'


def verify():
    record = json.loads((ROOT / 'sdk-release.json').read_text())
    for name, expected in record['sha256'].items():
        binary = ROOT / 'app/libs' / name
        actual = hashlib.sha256(binary.read_bytes()).hexdigest()
        assert actual == expected, f'Binary checksum mismatch: {name}'

    settings = (ROOT / 'settings.gradle').read_text()
    assert not re.search(r"include\s*\(?\s*['\"]:gpass_nearsome", settings)
    assert 'projectDir' not in settings, 'External project directory found'
    for path in ROOT.rglob('*'):
        relative = path.relative_to(ROOT)
        if any(part in {'.git', '.gradle', '.idea', '.kotlin', 'build'} for part in relative.parts):
            continue
        assert 'gpass_nearsome' not in relative.parts, f'SDK source directory: {relative}'
        if path.is_file():
            assert path.name not in {'mapping.txt', 'seeds.txt', 'usage.txt', 'configuration.txt'}
            assert not path.name.endswith('-sources.jar'), f'Source archive: {relative}'
            if path.suffix in {'.java', '.kt'}:
                text = path.read_text()
                assert not re.search(r'^\s*package\s+com\.antgroup\.glasses\.(nearsome|gpass_nearsome)\b', text, re.M), f'SDK source: {relative}'

    with ZipFile(SDK) as aar:
        assert 'classes.jar' in aar.namelist()
        for name in aar.namelist():
            assert not name.endswith(('.java', '.kt', '-sources.jar', 'mapping.txt'))
        with ZipFile(io.BytesIO(aar.read('classes.jar'))) as classes:
            names = set(classes.namelist())
            assert 'com/antgroup/glasses/nearsome/api/NSMSApi.class' in names
            for original in record['obfuscated_implementation_examples']:
                assert original.replace('.', '/') + '.class' not in names, f'Unobfuscated implementation: {original}'
            assert not any(name.endswith(('.java', '.kt')) for name in names)
    print('PASS: checksums, AAR contents, API entry point, obfuscation, and source isolation')


if __name__ == '__main__':
    verify()
