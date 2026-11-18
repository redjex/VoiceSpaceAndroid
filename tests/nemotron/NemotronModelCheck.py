"""python tests/nemotron/NemotronModelCheck.py PATH/TO/model_quantized.onnx

Desktop CPU check for the app's pinned graph/sidecar; needs numpy and onnxruntime.
Uses representative first, cached and partial-final chunk shapes. Timing excludes load.
"""
import hashlib
from pathlib import Path
import statistics
import sys
from time import perf_counter

import numpy as np
import onnxruntime as ort


def main(path):
    for file, digest in [(path, 'fff7d18c7439c9fdc1c6c4dfec924cb42d3344264ca879780dfaf7ee886e6c1e'),
                         (Path(str(path) + '_data'), '002d7483e1c865c35c82220fdb378f185ff213c6d35922b38ae421c8ec72c338')]:
        with file.open('rb') as f:
            assert hashlib.file_digest(f, 'sha256').hexdigest() == digest
    opt = ort.SessionOptions()
    opt.intra_op_num_threads, opt.inter_op_num_threads = 4, 1
    opt.enable_cpu_mem_arena = opt.enable_mem_pattern = False
    session = ort.InferenceSession(str(path), opt, providers=['CPUExecutionProvider'])
    rng = np.random.default_rng(123)
    for frames, cached in [(3040, 0), (3040, 304), (161, 304), (1, 0)]:
        n = (frames + 7) // 8
        x = rng.normal(-9, 2, (1, frames, 128)).astype('f')
        mask = np.ones((1, cached + n), dtype='int64')
        if frames % 8 == 1:
            x[:, -1] = 0
            mask[:, -1] = 0
        feeds = dict(input_features=x, attention_mask=mask,
                     cached_embeds=rng.normal(size=(1, cached, 512)).astype('f'))
        logits, embeds, silence = session.run(['logits', 'chunk_embeds', 'silence_embeds'], feeds)
        assert logits.shape == (1, (n + cached) * 8, 8) and embeds.shape == (1, n, 512)
        assert silence.shape == (512,) and all(np.isfinite(v).all() for v in [logits, embeds, silence])
        times = []
        for _ in range(5):
            t = perf_counter()
            single, = session.run(['logits'], feeds)
            times.append(1000 * (perf_counter() - t))
            np.testing.assert_array_equal(single, logits)
        print(f'ORT {ort.__version__}, frames={frames}, cached={cached}: logits-only median {statistics.median(times):.1f} ms')


if __name__ == '__main__':
    main(Path(sys.argv[1]))
