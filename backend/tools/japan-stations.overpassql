// Every railway station in Japan, as one point each. See build-japan-stations.mjs.
[out:json][timeout:180];
area["ISO3166-1"="JP"][admin_level=2]->.japan;
nwr(area.japan)["railway"~"^(station|halt)$"];
out center tags;
