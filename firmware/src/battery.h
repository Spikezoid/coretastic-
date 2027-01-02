// Ladestand aus der Spannung eines Lithium-Akkus. Ohne Arduino-Bezug.
#pragma once
/** Prozent 0..100, -1 = kein Akku messbar. */
inline int battPercent(int mv) {
  static const int v[11] = {3100, 3300, 3420, 3530, 3630, 3720, 3800, 3890, 3990, 4050, 4190};
  if (mv < 2500) return -1;
  if (mv <= v[0]) return 0;
  for (int i = 1; i < 11; i++) if (mv < v[i]) return 10 * (i - 1) + 10 * (mv - v[i - 1]) / (v[i] - v[i - 1]);
  return 100;
}
