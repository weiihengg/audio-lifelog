use lifelog_receiver::{
    classify_ipv4, load_or_create_token, render_pairing_qr_svg, EndpointKind, PairingPayload,
};
use std::net::Ipv4Addr;
use tempfile::TempDir;

#[test]
fn classifies_tailscale_cgnat_and_rfc1918_lan() {
    assert_eq!(classify_ipv4(Ipv4Addr::new(100, 64, 0, 1)), EndpointKind::Tailscale);
    assert_eq!(classify_ipv4(Ipv4Addr::new(100, 127, 255, 254)), EndpointKind::Tailscale);
    assert_eq!(classify_ipv4(Ipv4Addr::new(192, 168, 1, 42)), EndpointKind::Lan);
    assert_eq!(classify_ipv4(Ipv4Addr::new(10, 0, 0, 5)), EndpointKind::Lan);
    assert_eq!(classify_ipv4(Ipv4Addr::new(172, 16, 0, 9)), EndpointKind::Lan);
    assert_eq!(classify_ipv4(Ipv4Addr::new(8, 8, 8, 8)), EndpointKind::Other);
}

#[test]
fn token_persists_across_restarts() {
    let dir = TempDir::new().unwrap();
    let first = load_or_create_token(dir.path()).unwrap();
    assert!(!first.is_empty());
    let second = load_or_create_token(dir.path()).unwrap();
    assert_eq!(first, second);
}

#[test]
fn renders_pairing_qr_svg_with_url_and_token_json() {
    let payload = PairingPayload {
        url: "http://100.64.0.5:8765".into(),
        token: "tok-123".into(),
    };
    let svg = render_pairing_qr_svg(&payload).unwrap();
    assert!(svg.contains("<svg"));
    assert!(svg.contains("</svg>"));
}
