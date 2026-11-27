"""TimesFM 2.5 adapter. No synthetic fallback in production."""
import threading
from datetime import date, timedelta
import numpy as np
import pandas as pd

MODEL_ID = "google/timesfm-2.5-200m-pytorch"
_pipeline = None
_lock = threading.Lock()

def loaded():
    return _pipeline is not None

def forecast_frame(frame, start: date, days: int):
    global _pipeline
    last = pd.Timestamp(frame["date"].max()).date()
    offset = (start - last).days - 1
    horizon = offset + days
    if offset < 0 or days < 1 or horizon > 93:
        raise ValueError("Forecast window must follow history and fit within 93 days")
    groups = list(frame.sort_values(["id", "date"]).groupby("id", sort=True))
    inputs = [group["amount"].to_numpy(dtype=np.float32) for _, group in groups]
    with _lock:
        if _pipeline is None:
            import timesfm
            model = timesfm.TimesFM_2p5_200M_torch.from_pretrained(MODEL_ID, torch_compile=False)
            model.compile(timesfm.ForecastConfig(
                max_context=2048, max_horizon=128, normalize_inputs=True,
                per_core_batch_size=1, use_continuous_quantile_head=False,
                force_flip_invariance=True, infer_is_positive=True,
                fix_quantile_crossing=True))
            _pipeline = model
        point, _ = _pipeline.forecast(horizon=horizon, inputs=inputs)
    output = np.asarray(point)
    if output.shape != (len(groups), horizon) or not np.isfinite(output).all() or (output > 1e12).any():
        raise ValueError("Invalid or incomplete model prediction")
    return [{"id": str(item_id), "date": (start + timedelta(days=i)).isoformat(),
             "amount": max(0, round(float(output[row, offset + i])))}
            for row, (item_id, _) in enumerate(groups) for i in range(days)]
