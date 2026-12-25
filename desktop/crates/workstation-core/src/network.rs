use serde::{Deserialize, Serialize};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct NetworkAddress {
    pub kind: String,
    pub ip: String,
}

pub fn is_tailscale_ipv4(ip: Ipv4Addr) -> bool {
    let octets = ip.octets();
    // 100.64.0.0/10 -> first octet 100, second octet 64..=127
    octets[0] == 100 && (octets[1] & 0b1100_0000) == 64
}

pub fn is_tailscale_ipv6(ip: Ipv6Addr) -> bool {
    let segs = ip.segments();
    // Tailscale ULA prefix: fd7a:115c:a1e0::/48
    segs[0] == 0xfd7a && segs[1] == 0x115c && segs[2] == 0xa1e0
}

pub fn is_ula_ipv6(ip: Ipv6Addr) -> bool {
    (ip.segments()[0] & 0xfe00) == 0xfc00
}

fn is_virtual_interface(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.starts_with("docker")
        || lower.starts_with("veth")
        || lower.starts_with("virbr")
        || lower.starts_with("vmnet")
        || lower.starts_with("br-")
        || lower.starts_with("cni")
        || lower.starts_with("flannel")
}

pub fn detect_addresses() -> Vec<NetworkAddress> {
    let mut parsed: Vec<(u8, IpAddr, NetworkAddress)> = Vec::new();
    let Ok(ifaces) = local_ip_address::list_afinet_netifas() else {
        return Vec::new();
    };

    for (name, ip) in ifaces {
        if is_virtual_interface(&name) {
            continue;
        }
        let kind = match ip {
            IpAddr::V4(v4) => {
                if v4.is_loopback()
                    || v4.is_link_local()
                    || v4.is_unspecified()
                    || v4.is_multicast()
                    || v4.is_broadcast()
                {
                    continue;
                }
                if is_tailscale_ipv4(v4) {
                    "tailscale"
                } else {
                    "lan"
                }
            }
            IpAddr::V6(v6) => {
                if v6.is_loopback()
                    || v6.is_unspecified()
                    || v6.is_multicast()
                    || v6.is_unicast_link_local()
                {
                    continue;
                }
                if is_tailscale_ipv6(v6) {
                    "tailscale"
                } else if is_ula_ipv6(v6) {
                    "lan"
                } else {
                    continue;
                }
            }
        };

        let entry = NetworkAddress {
            kind: kind.to_string(),
            ip: ip.to_string(),
        };
        let rank = match (kind, ip) {
            ("tailscale", IpAddr::V4(_)) => 0,
            ("tailscale", IpAddr::V6(_)) => 1,
            (_, IpAddr::V4(_)) => 2,
            _ => 3,
        };
        if !parsed.iter().any(|(_, _, existing)| existing == &entry) {
            parsed.push((rank, ip, entry));
        }
    }

    parsed.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.cmp(&b.1)));
    parsed.into_iter().map(|(_, _, entry)| entry).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tailscale_prefix_helpers_match_expected_ranges() {
        assert!(is_tailscale_ipv4(Ipv4Addr::new(100, 64, 0, 1)));
        assert!(is_tailscale_ipv4(Ipv4Addr::new(100, 127, 255, 254)));
        assert!(!is_tailscale_ipv4(Ipv4Addr::new(100, 63, 255, 255)));
        assert!(!is_tailscale_ipv4(Ipv4Addr::new(192, 168, 1, 10)));

        let ts6: Ipv6Addr = "fd7a:115c:a1e0::1".parse().unwrap();
        let ula6: Ipv6Addr = "fd12:3456:789a::1".parse().unwrap();
        assert!(is_tailscale_ipv6(ts6));
        assert!(is_ula_ipv6(ts6));
        assert!(!is_tailscale_ipv6(ula6));
        assert!(is_ula_ipv6(ula6));
    }

    #[test]
    fn virtual_interface_filter_skips_container_bridges() {
        assert!(is_virtual_interface("docker0"));
        assert!(is_virtual_interface("veth123abc"));
        assert!(is_virtual_interface("br-9f8e"));
        assert!(!is_virtual_interface("eth0"));
        assert!(!is_virtual_interface("tailscale0"));
        assert!(!is_virtual_interface("en0"));
    }
}
