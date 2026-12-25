"""Generate the export version from the same manifest that aapt2 packages."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

manifest = Path(__file__).resolve().parents[1] / 'AndroidManifest.xml'
version = ET.parse(manifest).getroot().attrib['{http://schemas.android.com/apk/res/android}versionName']
if not re.fullmatch(r'[0-9]+(?:\.[0-9]+){2}(?:-[A-Za-z0-9.-]+)?', version):
    sys.exit('Invalid Android versionName')
Path(sys.argv[1]).write_text(
    'package com.lyrnox.heatup;\n'
    f'final class AppVersion {{ static final String NAME = "{version}"; }}\n',
    encoding='utf-8',
)
print(version)
