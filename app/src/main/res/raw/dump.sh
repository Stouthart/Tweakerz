# Every setting, property and device_config flag, a line each, under what it is: "<namespace> key=value" for a
# setting, "property [name]: [value]" for a property, "flag namespace/key=value" for a flag; each line of a value over
# more lines too. device_config may fail on its own: the rest still counts.
set -e -o pipefail
for ns in global secure system; do settings list $ns | sed "s|^|$ns |"; done
getprop | sed 's/^/property /'
{ device_config list 2>/dev/null || :; } | sed 's/^/flag /'
