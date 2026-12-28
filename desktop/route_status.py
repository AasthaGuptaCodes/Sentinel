def classify_route_reading(
    distance_m: float, accuracy_m: float | None, margin_m: float
) -> str:
    """Return 'near', 'away', or 'uncertain' for one simulated reading."""
    if accuracy_m is None:
        return "uncertain"

    if distance_m + accuracy_m <= margin_m:
        return "near"

    if distance_m - accuracy_m > margin_m:
        return "away"

    return "uncertain"
