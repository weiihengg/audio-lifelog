use serde::{Deserialize, Serialize};
use std::net::{IpAddr, Ipv4Addr};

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

pub fn detect_addresses() -> Vec<NetworkAddress> {
    let mut results = Vec::new();
    let Ok(ifaces) = local_ip_address::list_afinet_netifas() else {
        return results;
    };

    for (_name, ip) in ifaces {
        if let IpAddr::V4(v4) = ip {
            if v4.is_loopback() || v4.is_link_local() {
                continue;
            }
            let kind = if is_tailscale_ipv4(v4) {
                "tailscale"
            } else {
                "lan"
            };
            let entry = NetworkAddress {
                kind: kind.to_string(),
                ip: v4.to_string(),
            };
            if !results.contains(&entry) {
                results.push(entry);
            }
        }
    }

    // Sort Tailscale addresses first so the UI highlights them
    results.sort_by(|a, b| {
        let rank = |k: &str| if k == "tailscale" { 0 } else { 1 };
        rank(&a.kind).cmp(&rank(&b.kind)).then_with(|| a.ip.cmp(&b.ip))
    });
    results
}
