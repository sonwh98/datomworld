| VM | Variant | Runtime | Workload | Before Median (ms) | After Median (ms) | Speedup | Alloc Delta (bytes/run) | p95 (ms, B → A) | Min (ms, B → A) | Max (ms, B → A) | Samples B/A |
|---|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| semantic | A (transient map) | JVM | W1 | 1190.814 | 1137.285 | 1.047× | -133,599,904 | 1214.409 → 1151.796 | 1185.191 → 1129.243 | 1214.409 → 1151.796 | 7/7 |
| semantic | A (transient map) | JVM | W2 | 253.601 | 239.303 | 1.060× | -26,089,024 | 268.872 → 242.101 | 249.006 → 237.492 | 268.872 → 242.101 | 7/7 |
| semantic | A (transient map) | JVM | W3 | 99.271 | 93.485 | 1.062× | -11,920,008 | 103.663 → 96.128 | 98.453 → 93.295 | 103.663 → 96.128 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-50 | 1331.843 | 1261.878 | 1.055× | -113,087,904 | 1566.843 → 1322.945 | 1322.910 → 1255.807 | 1566.843 → 1322.945 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-500 | 1289.935 | 1234.497 | 1.045× | -131,519,904 | 1297.541 → 1313.763 | 1279.944 → 1216.657 | 1297.541 → 1313.763 | 7/7 |
| semantic | A (transient map) | JVM | W4-W1-5000 | 1278.520 | 1231.449 | 1.038× | -133,406,624 | 1291.147 → 1234.528 | 1272.760 → 1219.652 | 1291.147 → 1234.528 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-50 | 273.430 | 264.134 | 1.035× | -21,744,488 | 287.732 → 265.456 | 272.513 → 262.682 | 287.732 → 265.456 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-500 | 270.260 | 257.260 | 1.051× | -25,654,504 | 284.291 → 270.407 | 267.213 → 255.351 | 284.291 → 270.407 | 7/7 |
| semantic | A (transient map) | JVM | W4-W2-5000 | 280.019 | 256.025 | 1.094× | -26,045,792 | 304.451 → 267.622 | 267.048 → 255.212 | 304.451 → 267.622 | 7/7 |
| semantic | A (transient map) | JVM | W5 | 0.699 | 0.631 | 1.108× | +2,951 | 1.403 → 0.892 | 0.616 → 0.556 | 1.403 → 0.892 | 7/7 |
| semantic | A (transient map) | Node | W1 | 1039.493 | 927.600 | 1.121× | +5,433,072 | 1058.377 → 943.966 | 1022.942 → 922.788 | 1058.377 → 943.966 | 7/7 |
| semantic | A (transient map) | Node | W2 | 192.197 | 183.739 | 1.046× | +5,085,000 | 206.448 → 186.321 | 190.547 → 182.343 | 206.448 → 186.321 | 7/7 |
| semantic | A (transient map) | Node | W3 | 84.818 | 78.347 | 1.083× | -1,400,800 | 85.438 → 79.843 | 84.008 → 78.119 | 85.438 → 79.843 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-50 | 1060.189 | 968.390 | 1.095× | +6,790,424 | 1084.127 → 982.661 | 1054.881 → 964.530 | 1084.127 → 982.661 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-500 | 1013.892 | 918.378 | 1.104× | -2,901,016 | 1025.281 → 930.409 | 1008.482 → 911.534 | 1025.281 → 930.409 | 7/7 |
| semantic | A (transient map) | Node | W4-W1-5000 | 1020.257 | 904.941 | 1.127× | -6,973,512 | 1039.772 → 921.763 | 1005.080 → 900.318 | 1039.772 → 921.763 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-50 | 200.133 | 193.158 | 1.036× | -1,462,296 | 205.958 → 233.941 | 198.933 → 191.436 | 205.958 → 233.941 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-500 | 191.508 | 181.916 | 1.053× | -10,552,240 | 202.313 → 186.960 | 189.937 → 181.390 | 202.313 → 186.960 | 7/7 |
| semantic | A (transient map) | Node | W4-W2-5000 | 190.548 | 178.392 | 1.068× | +22,048,032 | 192.357 → 192.553 | 189.801 → 178.150 | 192.357 → 192.553 | 7/7 |
| semantic | A (transient map) | Node | W5 | 0.791 | 0.781 | 1.013× | +3,799 | 0.838 → 0.836 | 0.754 → 0.738 | 0.838 → 0.836 | 7/7 |
| semantic | A (transient map) | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | A (transient map) | Dart | W1 | 1128.255 | 1115.961 | 1.011× | — | 1144.876 → 1144.009 | 1118.063 → 1111.128 | 1144.876 → 1144.009 | 7/7 |
| semantic | A (transient map) | Dart | W2 | 233.935 | 237.935 | 0.983× | — | 252.922 → 238.523 | 232.063 → 237.273 | 252.922 → 238.523 | 7/7 |
| semantic | A (transient map) | Dart | W3 | 92.489 | 98.377 | 0.940× | — | 97.912 → 108.445 | 91.746 → 95.375 | 97.912 → 108.445 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-50 | 1224.558 | 1213.829 | 1.009× | — | 1235.711 → 1217.488 | 1214.065 → 1198.478 | 1235.711 → 1217.488 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-500 | 1158.732 | 1140.381 | 1.016× | — | 1166.219 → 1168.465 | 1149.987 → 1133.108 | 1166.219 → 1168.465 | 7/7 |
| semantic | A (transient map) | Dart | W4-W1-5000 | 1160.737 | 1136.871 | 1.021× | — | 1162.708 → 1153.605 | 1141.190 → 1124.554 | 1162.708 → 1153.605 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-50 | 250.587 | 256.964 | 0.975× | — | 264.293 → 261.882 | 250.184 → 256.119 | 264.293 → 261.882 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-500 | 244.096 | 240.844 | 1.014× | — | 255.683 → 243.645 | 237.010 → 240.179 | 255.683 → 243.645 | 7/7 |
| semantic | A (transient map) | Dart | W4-W2-5000 | 237.904 | 239.420 | 0.994× | — | 249.601 → 250.795 | 235.142 → 238.475 | 249.601 → 250.795 | 7/7 |
| semantic | A (transient map) | Dart | W5 | 1.466 | 1.396 | 1.050× | — | 1.940 → 2.392 | 0.977 → 0.972 | 1.940 → 2.392 | 7/7 |
| semantic | B (dense transient vector) | JVM | W1 | 1190.814 | 1084.647 | 1.098× | -194,398,872 | 1214.409 → 1111.378 | 1185.191 → 1080.119 | 1214.409 → 1111.378 | 7/7 |
| semantic | B (dense transient vector) | JVM | W2 | 253.601 | 235.009 | 1.079× | -22,498,032 | 268.872 → 250.032 | 249.006 → 232.814 | 268.872 → 250.032 | 7/7 |
| semantic | B (dense transient vector) | JVM | W3 | 99.271 | 93.582 | 1.061× | -12,078,464 | 103.663 → 94.176 | 98.453 → 92.504 | 103.663 → 94.176 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-50 | 1331.843 | 1241.951 | 1.072× | -140,606,872 | 1566.843 → 1264.478 | 1322.910 → 1232.988 | 1566.843 → 1264.478 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-500 | 1289.935 | 1189.495 | 1.084× | -189,528,472 | 1297.541 → 1210.516 | 1279.944 → 1178.086 | 1297.541 → 1210.516 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W1-5000 | 1278.520 | 1203.495 | 1.062× | -194,028,952 | 1291.147 → 1299.220 | 1272.760 → 1175.879 | 1291.147 → 1299.220 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-50 | 273.430 | 271.992 | 1.005× | -13,544,752 | 287.732 → 290.766 | 272.513 → 264.411 | 287.732 → 290.766 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-500 | 270.260 | 260.968 | 1.036× | -21,589,304 | 284.291 → 275.460 | 267.213 → 256.653 | 284.291 → 275.460 | 7/7 |
| semantic | B (dense transient vector) | JVM | W4-W2-5000 | 280.019 | 254.326 | 1.101× | -22,402,112 | 304.451 → 268.269 | 267.048 → 252.789 | 304.451 → 268.269 | 7/7 |
| semantic | B (dense transient vector) | JVM | W5 | 0.699 | 0.709 | 0.986× | +13,887 | 1.403 → 1.004 | 0.616 → 0.647 | 1.403 → 1.004 | 7/7 |
| semantic | B (dense transient vector) | Node | W1 | 1039.493 | 852.798 | 1.219× | +673,136 | 1058.377 → 866.510 | 1022.942 → 851.007 | 1058.377 → 866.510 | 7/7 |
| semantic | B (dense transient vector) | Node | W2 | 192.197 | 186.061 | 1.033× | +2,567,256 | 206.448 → 200.578 | 190.547 → 185.272 | 206.448 → 200.578 | 7/7 |
| semantic | B (dense transient vector) | Node | W3 | 84.818 | 76.238 | 1.113× | +5,743,960 | 85.438 → 76.983 | 84.008 → 75.965 | 85.438 → 76.983 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-50 | 1060.189 | 938.563 | 1.130× | +6,134,960 | 1084.127 → 956.490 | 1054.881 → 924.986 | 1084.127 → 956.490 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-500 | 1013.892 | 845.761 | 1.199× | -12,683,952 | 1025.281 → 856.924 | 1008.482 → 834.719 | 1025.281 → 856.924 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W1-5000 | 1020.257 | 842.355 | 1.211× | -28,939,792 | 1039.772 → 862.368 | 1005.080 → 840.184 | 1039.772 → 862.368 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-50 | 200.133 | 203.649 | 0.983× | -15,564,656 | 205.958 → 213.605 | 198.933 → 202.608 | 205.958 → 213.605 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-500 | 191.508 | 186.903 | 1.025× | -11,000,744 | 202.313 → 198.299 | 189.937 → 185.829 | 202.313 → 198.299 | 7/7 |
| semantic | B (dense transient vector) | Node | W4-W2-5000 | 190.548 | 184.059 | 1.035× | +19,572,984 | 192.357 → 195.387 | 189.801 → 182.876 | 192.357 → 195.387 | 7/7 |
| semantic | B (dense transient vector) | Node | W5 | 0.791 | 0.837 | 0.945× | +47,845 | 0.838 → 0.888 | 0.754 → 0.812 | 0.838 → 0.888 | 7/7 |
| semantic | B (dense transient vector) | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| semantic | B (dense transient vector) | Dart | W1 | 1128.255 | 696.792 | 1.619× | — | 1144.876 → 708.272 | 1118.063 → 687.535 | 1144.876 → 708.272 | 7/7 |
| semantic | B (dense transient vector) | Dart | W2 | 233.935 | 157.892 | 1.482× | — | 252.922 → 158.400 | 232.063 → 157.278 | 252.922 → 158.400 | 7/7 |
| semantic | B (dense transient vector) | Dart | W3 | 92.489 | 64.397 | 1.436× | — | 97.912 → 65.437 | 91.746 → 64.047 | 97.912 → 65.437 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-50 | 1224.558 | 801.989 | 1.527× | — | 1235.711 → 837.209 | 1214.065 → 796.109 | 1235.711 → 837.209 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-500 | 1158.732 | 717.970 | 1.614× | — | 1166.219 → 732.918 | 1149.987 → 715.914 | 1166.219 → 732.918 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W1-5000 | 1160.737 | 706.235 | 1.644× | — | 1162.708 → 735.155 | 1141.190 → 703.537 | 1162.708 → 735.155 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-50 | 250.587 | 176.797 | 1.417× | — | 264.293 → 177.576 | 250.184 → 175.810 | 264.293 → 177.576 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-500 | 244.096 | 160.446 | 1.521× | — | 255.683 → 160.968 | 237.010 → 159.735 | 255.683 → 160.968 | 7/7 |
| semantic | B (dense transient vector) | Dart | W4-W2-5000 | 237.904 | 159.117 | 1.495× | — | 249.601 → 166.637 | 235.142 → 158.531 | 249.601 → 166.637 | 7/7 |
| semantic | B (dense transient vector) | Dart | W5 | 1.466 | 1.222 | 1.200× | — | 1.940 → 2.184 | 0.977 → 0.893 | 1.940 → 2.184 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W1 | 592.265 | 247.074 | 2.397× | -813,606,624 | 607.263 → 249.088 | 588.377 → 243.750 | 607.263 → 249.088 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W2 | 139.634 | 59.933 | 2.330× | -192,897,136 | 140.288 → 71.688 | 139.439 → 59.013 | 140.288 → 71.688 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W3 | 53.991 | 23.730 | 2.275× | -71,490,600 | 55.478 → 24.986 | 53.207 → 23.599 | 55.478 → 24.986 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-50 | 623.793 | 271.507 | 2.298× | -738,342,640 | 631.184 → 282.394 | 617.070 → 269.710 | 631.184 → 282.394 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-500 | 621.206 | 260.048 | 2.389× | -806,080,240 | 634.113 → 265.889 | 617.308 → 258.804 | 634.113 → 265.889 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W1-5000 | 620.287 | 256.784 | 2.416× | -812,854,000 | 648.419 → 270.231 | 615.752 → 255.793 | 648.419 → 270.231 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-50 | 144.635 | 64.598 | 2.239× | -177,133,552 | 157.408 → 66.325 | 143.169 → 64.330 | 157.408 → 66.325 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-500 | 143.817 | 60.945 | 2.360× | -191,322,880 | 145.415 → 62.297 | 143.490 → 60.686 | 145.415 → 62.297 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W4-W2-5000 | 143.943 | 61.585 | 2.337× | -192,741,208 | 145.643 → 71.796 | 143.144 → 60.125 | 145.643 → 71.796 | 7/7 |
| debruijn.register | Transient registers and call stack | JVM | W5 | 3.464 | 3.228 | 1.073× | -3,133,067 | 3.640 → 3.618 | 3.382 → 3.017 | 3.640 → 3.618 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W1 | 1654.651 | 662.454 | 2.498× | -7,691,560 | 1675.681 → 681.476 | 1616.601 → 659.318 | 1675.681 → 681.476 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W2 | 382.421 | 164.580 | 2.324× | -7,876,656 | 384.190 → 170.539 | 381.456 → 164.253 | 384.190 → 170.539 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W3 | 145.329 | 66.987 | 2.170× | +14,705,472 | 163.605 → 67.801 | 144.396 → 66.172 | 163.605 → 67.801 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-50 | 1703.248 | 729.875 | 2.334× | -18,489,984 | 1752.828 → 757.840 | 1695.970 → 723.778 | 1752.828 → 757.840 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-500 | 1728.992 | 660.452 | 2.618× | +17,587,472 | 1741.375 → 679.549 | 1702.610 → 656.834 | 1741.375 → 679.549 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W1-5000 | 1723.072 | 656.905 | 2.623× | +17,727,536 | 1953.323 → 676.365 | 1710.350 → 647.258 | 1953.323 → 676.365 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-50 | 404.623 | 176.607 | 2.291× | -25,842,032 | 409.727 → 178.088 | 401.806 → 174.619 | 409.727 → 178.088 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-500 | 408.230 | 161.182 | 2.533× | +5,664,840 | 443.323 → 163.258 | 405.477 → 159.941 | 443.323 → 163.258 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W4-W2-5000 | 407.033 | 159.232 | 2.556× | -1,415,048 | 440.766 → 162.663 | 403.390 → 158.465 | 440.766 → 162.663 | 7/7 |
| debruijn.register | Transient registers and call stack | Node | W5 | 6.393 | 6.505 | 0.983× | +2,465,921 | 6.654 → 7.028 | 6.352 → 6.403 | 6.654 → 7.028 | 7/7 |
| debruijn.register | Transient registers and call stack | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.register | Transient registers and call stack | Dart | W1 | 1751.531 | 584.849 | 2.995× | — | 1762.389 → 598.343 | 1735.846 → 581.406 | 1762.389 → 598.343 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W2 | 431.737 | 175.202 | 2.464× | — | 446.836 → 189.561 | 428.443 → 174.274 | 446.836 → 189.561 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W3 | 160.227 | 65.049 | 2.463× | — | 172.822 → 65.432 | 159.350 → 64.822 | 172.822 → 65.432 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-50 | 1765.483 | 643.526 | 2.743× | — | 1808.334 → 665.427 | 1755.291 → 641.798 | 1808.334 → 665.427 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-500 | 1772.188 | 605.039 | 2.929× | — | 1809.039 → 616.747 | 1754.835 → 604.102 | 1809.039 → 616.747 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W1-5000 | 1769.690 | 601.237 | 2.943× | — | 1797.012 → 609.913 | 1755.674 → 598.613 | 1797.012 → 609.913 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-50 | 434.376 | 188.589 | 2.303× | — | 450.617 → 189.456 | 432.719 → 186.332 | 450.617 → 189.456 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-500 | 436.431 | 177.674 | 2.456× | — | 464.865 → 183.820 | 432.334 → 176.636 | 464.865 → 183.820 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W4-W2-5000 | 432.827 | 175.954 | 2.460× | — | 446.406 → 180.665 | 430.319 → 175.028 | 446.406 → 180.665 | 7/7 |
| debruijn.register | Transient registers and call stack | Dart | W5 | 6.538 | 6.065 | 1.078× | — | 10.688 → 9.432 | 5.834 → 5.806 | 10.688 → 9.432 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W1 | 708.347 | 245.727 | 2.883× | -841,606,816 | 723.714 → 248.945 | 705.771 → 243.701 | 723.714 → 248.945 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W2 | 150.585 | 48.970 | 3.075× | -222,045,048 | 159.806 → 58.275 | 145.375 → 48.623 | 159.806 → 58.275 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W3 | 55.314 | 19.935 | 2.775× | -71,330,816 | 56.861 → 20.293 | 55.204 → 19.785 | 56.861 → 20.293 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-50 | 760.630 | 299.475 | 2.540× | -697,526,832 | 772.867 → 305.530 | 756.811 → 295.799 | 772.867 → 305.530 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-500 | 761.276 | 265.740 | 2.865× | -827,198,832 | 814.817 → 276.573 | 758.666 → 264.170 | 814.817 → 276.573 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W1-5000 | 786.816 | 260.481 | 3.021× | -840,166,032 | 834.162 → 274.925 | 774.150 → 259.814 | 834.162 → 274.925 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-50 | 156.322 | 60.089 | 2.602× | -192,267,408 | 157.175 → 61.480 | 155.002 → 59.566 | 157.175 → 61.480 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-500 | 159.970 | 52.196 | 3.065× | -219,069,168 | 169.365 → 53.243 | 155.443 → 51.597 | 169.365 → 53.243 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W4-W2-5000 | 155.426 | 52.233 | 2.976× | -221,749,032 | 167.648 → 55.627 | 153.948 → 51.221 | 167.648 → 55.627 | 7/7 |
| debruijn.stack | Transient operand and call stacks | JVM | W5 | 0.454 | 0.603 | 0.753× | -19,768 | 0.490 → 0.893 | 0.434 → 0.545 | 0.490 → 0.893 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W1 | 2062.948 | 644.691 | 3.200× | -12,620,640 | 2112.130 → 729.672 | 2031.977 → 619.380 | 2112.130 → 729.672 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W2 | 430.003 | 125.441 | 3.428× | -1,334,288 | 435.142 → 142.776 | 427.224 → 124.398 | 435.142 → 142.776 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W3 | 165.037 | 48.852 | 3.378× | -4,486,792 | 168.017 → 49.954 | 162.530 → 48.376 | 168.017 → 49.954 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-50 | 2221.769 | 719.784 | 3.087× | +9,655,680 | 2245.985 → 745.133 | 2203.781 → 716.507 | 2245.985 → 745.133 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-500 | 2214.844 | 621.274 | 3.565× | +2,418,664 | 2230.130 → 653.848 | 2199.662 → 614.695 | 2230.130 → 653.848 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W1-5000 | 2206.568 | 623.273 | 3.540× | +13,547,016 | 2223.484 → 641.803 | 2196.431 → 612.846 | 2223.484 → 641.803 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-50 | 464.194 | 154.749 | 3.000× | +23,049,104 | 468.232 → 169.213 | 461.742 → 153.434 | 468.232 → 169.213 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-500 | 464.315 | 123.727 | 3.753× | +1,308,896 | 476.921 → 125.505 | 459.073 → 123.144 | 476.921 → 125.505 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W4-W2-5000 | 465.627 | 120.342 | 3.869× | +22,392,008 | 468.872 → 122.085 | 462.288 → 119.433 | 468.872 → 122.085 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Node | W5 | 0.837 | 0.865 | 0.967× | -403,213 | 0.936 → 1.757 | 0.770 → 0.783 | 0.936 → 1.757 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Jolt | W1 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W2 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W3 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W1-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-50 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-500 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W4-W2-5000 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Jolt | W5 | — | — | — | — | — → — | — → — | — → — | 0/0 |
| debruijn.stack | Transient operand and call stacks | Dart | W1 | 1877.686 | 523.531 | 3.587× | — | 1883.468 → 560.446 | 1864.939 → 507.441 | 1883.468 → 560.446 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W2 | 397.012 | 97.628 | 4.067× | — | 412.034 → 98.661 | 395.262 → 97.125 | 412.034 → 98.661 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W3 | 145.853 | 41.470 | 3.517× | — | 146.611 → 42.511 | 145.386 → 41.080 | 146.611 → 42.511 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-50 | 1964.416 | 590.524 | 3.327× | — | 1974.335 → 603.741 | 1940.723 → 589.137 | 1974.335 → 603.741 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-500 | 1933.746 | 518.712 | 3.728× | — | 1976.485 → 575.886 | 1927.708 → 516.473 | 1976.485 → 575.886 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W1-5000 | 1944.576 | 510.608 | 3.808× | — | 1958.794 → 527.471 | 1931.793 → 508.606 | 1958.794 → 527.471 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-50 | 409.656 | 113.804 | 3.600× | — | 419.704 → 114.432 | 408.218 → 113.543 | 419.704 → 114.432 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-500 | 411.419 | 97.992 | 4.198× | — | 473.598 → 98.915 | 408.185 → 96.923 | 473.598 → 98.915 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W4-W2-5000 | 408.955 | 95.278 | 4.292× | — | 420.234 → 95.351 | 406.796 → 94.933 | 420.234 → 95.351 | 7/7 |
| debruijn.stack | Transient operand and call stacks | Dart | W5 | 0.785 | 1.350 | 0.582× | — | 1.050 → 1.933 | 0.749 → 0.949 | 1.050 → 1.933 | 7/7 |
