use axum::Router;
use rcgen::generate_simple_self_signed;
use rustls::pki_types::CertificateDer;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::Cursor;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Semaphore;

const TLS_HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
const MAX_CONCURRENT_CONNECTIONS: usize = 64;

#[derive(Debug, Clone)]
pub struct TlsIdentity {
    pub cert_pem: String,
    pub key_pem: String,
    pub cert_sha256: String,
}

fn sha256_der_from_pem(cert_pem: &str) -> std::io::Result<String> {
    let mut reader = Cursor::new(cert_pem.as_bytes());
    let certs: Vec<CertificateDer<'_>> =
        rustls_pemfile::certs(&mut reader).collect::<Result<Vec<_>, _>>()?;
    let first = certs.first().ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "no certificate in PEM")
    })?;
    let mut hasher = Sha256::new();
    hasher.update(first.as_ref());
    Ok(hex::encode(hasher.finalize()))
}

pub fn load_or_create_tls_identity(
    config_dir: &Path,
    san_hosts: &[String],
) -> std::io::Result<TlsIdentity> {
    fs::create_dir_all(config_dir)?;
    let cert_path = config_dir.join("tls_cert.pem");
    let key_path = config_dir.join("tls_key.pem");

    if cert_path.exists() && key_path.exists() {
        if let (Ok(cert_pem), Ok(key_pem)) = (
            fs::read_to_string(&cert_path),
            fs::read_to_string(&key_path),
        ) {
            if !cert_pem.trim().is_empty() && !key_pem.trim().is_empty() {
                if let Ok(cert_sha256) = sha256_der_from_pem(&cert_pem) {
                    let candidate = TlsIdentity {
                        cert_pem,
                        key_pem,
                        cert_sha256,
                    };
                    if rustls_server_config(&candidate).is_ok() {
                        #[cfg(unix)]
                        {
                            use std::os::unix::fs::PermissionsExt;
                            let _ = fs::set_permissions(&key_path, fs::Permissions::from_mode(0o600));
                        }
                        return Ok(candidate);
                    }
                }
            }
        }
    }

    let mut hosts: Vec<String> = Vec::new();
    for h in san_hosts
        .iter()
        .map(String::as_str)
        .chain(["127.0.0.1", "localhost", "::1"])
    {
        if !hosts.iter().any(|existing| existing == h) {
            hosts.push(h.to_string());
        }
    }

    let certified = generate_simple_self_signed(hosts).map_err(|e| {
        std::io::Error::other(format!("failed to generate self-signed certificate: {e}"))
    })?;
    let cert_pem = certified.cert.pem();
    let key_pem = certified.key_pair.serialize_pem();
    let cert_sha256 = sha256_der_from_pem(&cert_pem)?;

    let cert_tmp = config_dir.join(".tls_cert.pem.tmp");
    let key_tmp = config_dir.join(".tls_key.pem.tmp");
    {
        use std::io::Write;
        let mut cert_file = fs::File::create(&cert_tmp)?;
        cert_file.write_all(cert_pem.as_bytes())?;
        cert_file.sync_all()?;
    }
    #[cfg(unix)]
    {
        use std::io::Write;
        use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
        let mut key_file = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o600)
            .open(&key_tmp)?;
        key_file.write_all(key_pem.as_bytes())?;
        key_file.sync_all()?;
        fs::set_permissions(&key_tmp, fs::Permissions::from_mode(0o600))?;
    }
    #[cfg(not(unix))]
    {
        use std::io::Write;
        let mut key_file = fs::File::create(&key_tmp)?;
        key_file.write_all(key_pem.as_bytes())?;
        key_file.sync_all()?;
    }
    fs::rename(&key_tmp, &key_path)?;
    fs::rename(&cert_tmp, &cert_path)?;

    Ok(TlsIdentity {
        cert_pem,
        key_pem,
        cert_sha256,
    })
}

pub fn rustls_server_config(
    identity: &TlsIdentity,
) -> std::io::Result<Arc<rustls::ServerConfig>> {
    // shortcut: ring provider lacks post-quantum support; swap when migrating to aws-lc-rs.
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();

    let mut cert_reader = Cursor::new(identity.cert_pem.as_bytes());
    let certs: Vec<CertificateDer<'static>> =
        rustls_pemfile::certs(&mut cert_reader).collect::<Result<Vec<_>, _>>()?;
    if certs.is_empty() {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "empty TLS certificate chain",
        ));
    }

    let mut key_reader = Cursor::new(identity.key_pem.as_bytes());
    let key = rustls_pemfile::private_key(&mut key_reader)?.ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidData, "missing TLS private key")
    })?;

    let mut config = rustls::ServerConfig::builder()
        .with_no_client_auth()
        .with_single_cert(certs, key)
        .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e.to_string()))?;
    config.alpn_protocols = vec![b"h2".to_vec(), b"http/1.1".to_vec()];
    Ok(Arc::new(config))
}

pub async fn serve_tls(
    listener: tokio::net::TcpListener,
    router: Router,
    tls_config: Arc<rustls::ServerConfig>,
) -> std::io::Result<()> {
    let acceptor = tokio_rustls::TlsAcceptor::from(tls_config);
    let semaphore = Arc::new(Semaphore::new(MAX_CONCURRENT_CONNECTIONS));
    loop {
        let (stream, _) = match listener.accept().await {
            Ok(pair) => pair,
            Err(err) => {
                eprintln!("TLS listener transient accept error: {err}");
                tokio::time::sleep(Duration::from_millis(50)).await;
                continue;
            }
        };
        let Ok(permit) = semaphore.clone().try_acquire_owned() else {
            drop(stream);
            continue;
        };
        let acceptor = acceptor.clone();
        let service = hyper_util::service::TowerToHyperService::new(router.clone());
        tokio::spawn(async move {
            let _permit = permit;
            let Ok(Ok(tls_stream)) =
                tokio::time::timeout(TLS_HANDSHAKE_TIMEOUT, acceptor.accept(stream)).await
            else {
                return;
            };
            let io = hyper_util::rt::TokioIo::new(tls_stream);
            let builder =
                hyper_util::server::conn::auto::Builder::new(hyper_util::rt::TokioExecutor::new());
            let _ = builder.serve_connection(io, service).await;
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn tls_identity_persists_and_computes_stable_sha256() {
        let dir = TempDir::new().unwrap();
        let hosts = vec!["127.0.0.1".to_string(), "localhost".to_string()];

        let first = load_or_create_tls_identity(dir.path(), &hosts).unwrap();
        assert!(first.cert_pem.contains("BEGIN CERTIFICATE"));
        assert!(first.key_pem.contains("BEGIN PRIVATE KEY"));
        assert_eq!(first.cert_sha256.len(), 64);

        let second = load_or_create_tls_identity(dir.path(), &hosts).unwrap();
        assert_eq!(first.cert_sha256, second.cert_sha256);
        assert_eq!(first.cert_pem, second.cert_pem);
    }

    #[test]
    fn corrupt_tls_key_recovers_without_panicking() {
        let dir = TempDir::new().unwrap();
        let hosts = vec!["127.0.0.1".to_string()];
        let _ = load_or_create_tls_identity(dir.path(), &hosts).unwrap();

        fs::write(dir.path().join("tls_key.pem"), b"corrupt-key-bytes").unwrap();
        let recovered = load_or_create_tls_identity(dir.path(), &hosts).unwrap();
        assert!(rustls_server_config(&recovered).is_ok());
    }

    #[tokio::test]
    async fn serve_tls_encrypts_and_rejects_untrusted_or_cleartext_clients() {
        use crate::receiver::{build_router, ReceiverState};

        let dir = TempDir::new().unwrap();
        let identity =
            load_or_create_tls_identity(dir.path(), &["127.0.0.1".to_string()]).unwrap();
        let tls_config = rustls_server_config(&identity).unwrap();

        let state = Arc::new(ReceiverState::new(
            dir.path().to_path_buf(),
            "secret-token".to_string(),
        ));
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = serve_tls(listener, build_router(state), tls_config).await;
        });

        let cert = reqwest::Certificate::from_pem(identity.cert_pem.as_bytes()).unwrap();
        let trusted_client = reqwest::Client::builder()
            .add_root_certificate(cert)
            .build()
            .unwrap();

        let ok_res = trusted_client
            .get(format!("https://{addr}/health"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(ok_res.status(), 200);

        // Untrusted client (no pinned cert) must fail TLS handshake
        let untrusted_client = reqwest::Client::new();
        let untrusted_err = untrusted_client
            .get(format!("https://{addr}/health"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await;
        assert!(untrusted_err.is_err());

        // Cleartext HTTP to the TLS port must fail
        let cleartext_err = untrusted_client
            .get(format!("http://{addr}/health"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await;
        assert!(cleartext_err.is_err());
    }
}
