"""Recebe somente PCM 16 bits mono a 16 kHz pela entrada padrão."""
from pathlib import Path
import sys
import numpy as np
from pywhispercpp.model import Model

audio = np.frombuffer(sys.stdin.buffer.read(480002), dtype='<i2')
if not 5600 <= len(audio) <= 240000 or np.max(np.abs(audio.astype('int32'))) < 250:
    sys.exit(0)
modelo = Model(str(Path.cwd() / 'voz.bin'), language='pt', n_threads=2,
               print_progress=False, print_realtime=False, no_context=True,
               redirect_whispercpp_logs_to=None)
partes = modelo.transcribe(audio.astype('float32') / 32768, temperature=0.0)
print(' '.join(s.text.strip() for s in partes)[:400])
