# ¿El código de octubre de 2025 rinde distinto del actual?

Los valores del Cuadro 21 (V4-C, 857 ms con 8 hilos) se midieron en octubre de 2025 con el commit `d7c0afd` de V4. En abril de 2026
el commit `1d05ca7` corrigió el cierre del pool de hilos (`thread_pool.c` y una línea de `algorithm.c`). Para descartar que ese cambio
explique la diferencia con esta campaña, se compilaron los dos commits con el mismo compilador y se corrieron intercalados, 6 veces
cada uno, con 1 y 8 hilos y lote 100 sobre `net_3_omega.json`. El 4 de diciembre de 2026, en la misma máquina de la campaña.

| Commit | Hilos | Nodos | Mediana interna (ms) | Corridas (ms) |
|---|---:|---:|---:|---|
| `d7c0afd` (octubre 2025) | 1 | 146.930 | 1.672 | 1658, 1650, 1661, 1682, 1682, 1687 |
| `299333b` (actual) | 1 | 146.930 | 1.656 | 1664, 1638, 1680, 1661, 1650, 1644 |
| `d7c0afd` (octubre 2025) | 8 | 146.930 | 600 | 614, 590, 585, 601, 599, 630 |
| `299333b` (actual) | 8 | 146.930 | 589 | 587, 602, 589, 588, 597, 589 |

Los dos commits rinden igual. La diferencia con el Cuadro 21 se debe a la máquina y a que allí se registró una corrida por
configuración, no al cambio de código.

El binario de `d7c0afd` termina con una violación de segmento (código 139) después de imprimir las estadísticas. Es el error de cierre
del pool que corrigió `1d05ca7` (respaldo A11 de la presentación). Por eso la salida se capturó con una pseudoterminal (`script -q`):
si la salida va a un pipe, queda en el búfer y se pierde al fallar.

Datos crudos: `corridas_viejo_vs_actual.txt`.
