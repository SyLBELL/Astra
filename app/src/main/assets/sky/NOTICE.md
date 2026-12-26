# Sky catalog attribution

`stars.tsv` and `triangles.bin` are adapted from HYG Database v4.1 by David Nash / Astronexus. Source: https://github.com/astronexus/HYG-Database/blob/main/hyg/CURRENT/hygdata_v41.csv . The source combines the Hipparcos, Yale Bright Star and Gliese catalogs.

The adapted catalog and derived triangle index are distributed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Changes include magnitude filtering, field selection, conversion of right ascension to degrees and generation of triangle indices. The application code is separate from these data files. Rebuild with `tools/sky/build_catalog.py`.
