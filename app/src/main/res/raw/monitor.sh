# Monitor: what the CPU and GPU do, each second, as the shell may read it, for as long as Tweakerz keeps the connection.
# The shell's own read and echo only, so the one program each second starts is sleep. First, once, each CPU policy:
#   C <policy> <top speed in kHz> <its cores>
# then each second, ending in E: each line of /proc/stat's cpu lines, up to the first that isn't one (S, an offline core
# has none), each policy's speed now (F), the load average (L), the pressure stalls in the last 10 seconds where the
# kernel lets the shell read them (P), the GPU busy in percent (U), or as busy and total time where only that may be
# read (G), and its speed in Hz (H).
c=/sys/devices/system/cpu/cpufreq g=/sys/class/kgsl/kgsl-3d0
for p in $c/policy*; do read -r m <$p/cpuinfo_max_freq && read -r r <$p/related_cpus && echo "C ${p##*y} $m $r"; done 2>/dev/null
while :; do
  while read -r k a b d e f h i j x; do
    case $k in cpu*) echo "S $k $a $b $d $e $f $h $i $j" ;; *) break ;; esac
  done </proc/stat
  for p in $c/policy*; do read -r f <$p/scaling_cur_freq && echo "F ${p##*y} $f"; done 2>/dev/null
  read -r a b d x </proc/loadavg && echo "L $a $b $d"
  for k in cpu memory io; do read -r x a x </proc/pressure/$k && echo "P $k ${a#avg10=}"; done 2>/dev/null
  { read -r a x <$g/gpu_busy_percentage && echo "U $a"; } 2>/dev/null ||
    { read -r a b <$g/gpubusy && echo "G $a $b"; } 2>/dev/null
  { read -r a <$g/devfreq/cur_freq && echo "H $a"; } 2>/dev/null
  echo E
  sleep 1
done
