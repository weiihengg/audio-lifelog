use crate::network::{is_tailscale_ipv4, is_tailscale_ipv6, is_ula_ipv6};
use std::net::IpAddr;

pub const MAX_ERROR_BODY_BYTES: usize = 8 * 1024;

pub fn truncate_str(s: &str, max_bytes: usize) -> String {
    if s.len() <= max_bytes {
        return s.to_string();
    }
    let mut end = max_bytes;
    while !s.is_char_boundary(end) && end > 0 {
        end -= 1;
    }
    format!("{}… (truncated)", &s[..end])
}

pub fn is_local_or_private_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    let bare = lower.trim_start_matches('[').trim_end_matches(']');
    if bare == "localhost" || bare.ends_with(".local") || bare.ends_with(".ts.net") {
        return true;
    }
    match bare.parse::<IpAddr>() {
        Ok(IpAddr::V4(v4)) => v4.is_loopback() || v4.is_private() || is_tailscale_ipv4(v4),
        Ok(IpAddr::V6(v6)) => v6.is_loopback() || is_tailscale_ipv6(v6) || is_ula_ipv6(v6),
        Err(_) => false,
    }
}

pub fn split_authority_and_path(rest: &str) -> (&str, &str) {
    match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    }
}

fn parse_port(port_part: &str) -> Result<u16, String> {
    if port_part.is_empty() || !port_part.bytes().all(|b| b.is_ascii_digit()) {
        return Err("Invalid port number".to_string());
    }
    let port: u16 = port_part
        .parse()
        .map_err(|_| "Invalid port number".to_string())?;
    if port == 0 {
        return Err("Port must be between 1 and 65535".to_string());
    }
    Ok(port)
}

fn extract_host_and_port(authority: &str) -> Result<(String, Option<u16>), String> {
    if authority.is_empty() || authority.contains('@') {
        return Err("URL must contain a host without embedded credentials".to_string());
    }
    if authority.starts_with('[') {
        let Some(end) = authority.find(']') else {
            return Err("Unclosed IPv6 host".to_string());
        };
        let inner = &authority[1..end];
        if inner.parse::<std::net::Ipv6Addr>().is_err() {
            return Err("Invalid IPv6 host literal".to_string());
        }
        let port = if let Some(port_part) = authority[end + 1..].strip_prefix(':') {
            Some(parse_port(port_part)?)
        } else if end + 1 != authority.len() {
            return Err("Invalid IPv6 authority".to_string());
        } else {
            None
        };
        return Ok((authority[..=end].to_ascii_lowercase(), port));
    }

    if authority.matches(':').count() > 1 {
        return Err("IPv6 hosts must be wrapped in brackets, e.g. http://[::1]:8888".to_string());
    }

    let (host, port) = if let Some((h, port_part)) = authority.split_once(':') {
        (h, Some(parse_port(port_part)?))
    } else {
        (authority, None)
    };
    if host.is_empty() {
        return Err("URL host cannot be empty".to_string());
    }
    Ok((host.to_ascii_lowercase(), port))
}

/// Validates and normalizes an HTTP(S) base URL using the repo's fail-closed transport policy:
/// allows `https://` for any host and `http://` strictly for loopback, RFC1918, Tailscale, or `*.local`.
pub fn validate_base_url(raw: &str, default_path: Option<&str>) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("Base URL cannot be empty".to_string());
    }
    if trimmed.chars().any(char::is_whitespace) || trimmed.chars().any(char::is_control) {
        return Err("Base URL must not contain whitespace or control characters".to_string());
    }
    if trimmed.contains('?') || trimmed.contains('#') || trimmed.contains('\\') {
        return Err("Base URL must not contain query strings, fragments, or backslashes".to_string());
    }

    let Some((scheme_raw, rest)) = trimmed.split_once("://") else {
        return Err("Base URL must start with http:// or https://".to_string());
    };
    let scheme = scheme_raw.to_ascii_lowercase();
    if scheme != "http" && scheme != "https" {
        return Err("Base URL must start with http:// or https://".to_string());
    }

    let (authority, path) = split_authority_and_path(rest);
    if path.split('/').any(|seg| seg == "..") {
        return Err("Base URL path must not contain '..' segments".to_string());
    }
    let (host, port) = extract_host_and_port(authority)?;

    if scheme == "http" && !is_local_or_private_host(&host) {
        return Err(format!(
            "Cleartext http:// is blocked for public host '{host}'. Use https:// or a local/Tailscale address."
        ));
    }

    let trimmed_path = path.trim_end_matches('/');
    let normalized_path = if trimmed_path.is_empty() {
        default_path.unwrap_or("")
    } else {
        trimmed_path
    };
    let auth_norm = match port {
        Some(p) => format!("{host}:{p}"),
        None => host,
    };

    Ok(format!("{scheme}://{auth_norm}{normalized_path}"))
}

/// Extract normalized origin (`scheme://host[:port]`) for credential-scoping comparisons.
pub fn url_origin(raw: &str, default_path: Option<&str>) -> Result<String, String> {
    let normalized = validate_base_url(raw, default_path)?;
    let (scheme, rest) = normalized
        .split_once("://")
        .ok_or_else(|| "Malformed URL".to_string())?;
    let (authority, _) = split_authority_and_path(rest);
    Ok(format!("{scheme}://{authority}"))
}
