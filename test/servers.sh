#!/bin/bash
# Drei echte WireGuard-Server mit bekannter Bandbreite. b ist der schnellste, d antwortet nie.
set -e; cd "$(dirname "$0")"
modprobe wireguard; R="["; port=51820
sysctl -qw net.ipv4.ping_group_range="0 2147483647"
for x in "a 25 Amsterdam" "b 70 Rotterdam" "c 8 Utrecht"; do set -- $x; n=mock-$1; i=wg-$1; k=$(wg genkey)
  ip netns add $n; ip link add $i type wireguard; ip link set $i netns $n
  ip netns exec $n wg set $i private-key <(echo $k) listen-port $port
  ip -n $n addr add 10.64.0.1/32 dev $i; ip -n $n addr add 10.0.2.2/32 dev lo; ip -n $n link set lo up; ip -n $n link set $i mtu 1280 up; ip -n $n route add 10.64.0.5/32 dev $i
  ip netns exec $n ethtool -K $i gso off tso off gro off || true   # sonst verwirft tbf ganze 64-KB-Bloecke
  ip netns exec $n tc qdisc add dev $i root tbf rate ${2}mbit burst 32kb latency 250ms
  ip netns exec $n python3 mock.py $n > /dev/null 2>&1 &
  R="$R{\"hostname\":\"mock-$1\",\"country_code\":\"nl\",\"country_name\":\"Netherlands\",\"city_name\":\"$3\",\"active\":true,\"provider\":\"T\",\"ipv4_addr_in\":\"10.0.2.2\",\"network_port_speed\":10,\"type\":\"wireguard\",\"pubkey\":\"$(echo $k | wg pubkey)\",\"test_port\":$port},"; port=$((port+1))
done
R="$R{\"hostname\":\"mock-d\",\"country_code\":\"hu\",\"country_name\":\"Hungary\",\"city_name\":\"Budapest\",\"active\":true,\"provider\":\"T\",\"ipv4_addr_in\":\"10.0.2.2\",\"network_port_speed\":10,\"type\":\"wireguard\",\"pubkey\":\"$(wg genkey | wg pubkey)\",\"test_port\":51999}]"
echo "$R" > /tmp/relays.json
WG=1 python3 mock.py direkt /tmp/relays.json > /tmp/mock.log 2>&1 &
sleep 1; curl -sf http://127.0.0.1:8080/whoami; echo
