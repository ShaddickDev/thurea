//! Thurea's shared brain, used unchanged by the Android app (through JNI) and by the
//! Linux/Windows agent.
//!
//! * [`policy`]  — the one family policy every device enforces (DNS, blocklist, app rules),
//!                 signed by a parent once there is a family.
//! * [`family`]  — parents, children's devices, children's rules, the app/site catalog.
//! * [`desktop`] — children's accounts on shared computers: programs, sessions, sites.
//! * [`matcher`] — "is this site blocked?", with subdomains.
//! * [`status`]  — protection checks. Missing evidence is `Unknown`, never `Ok`.
//! * [`mesh`]    — authenticated heartbeats between the household's devices, policy sync,
//!                 and alerts when a device drops its protection or goes quiet.
//! * [`net`]     — the UDP loop that carries the mesh (std only, runs on every platform).
//! * [`relay`]   — the self-hosted relay: devices reach each other from anywhere (ciphertext only).
//! * [`screen`]  — screen time: limits, bedtime, pause, lock, offline codes.
//! * [`qr`]      — QR codes for one-scan phone setup.
//! * [`buddy`]   — an adult's opt-in buddy: alerts that something happened, never what.
//! * [`buddynet`] — carries buddy alerts over the relay (one small UDP socket).
//! * [`bend`]    — bulk audits on the Bend/HVM parallel runtime, with an exact Rust re-check.
//! * [`apps`]    — is this installed Android app an adult one?
//! * [`verses`]  — verse of the day (NIV), the same on every device.
//! * [`words`]   — is this text a porn search? (apps on the phone; the browser has its own copy)

pub mod apps;
pub mod bend;
pub mod buddy;
pub mod buddynet;
pub mod crypto;
pub mod desktop;
pub mod family;
pub mod matcher;
pub mod mesh;
pub mod net;
pub mod policy;
pub mod qr;
pub mod relay;
pub mod screen;
pub mod status;
pub mod verses;
pub mod words;

pub use matcher::DomainSet;
pub use mesh::{Event, Mesh};
pub use policy::Policy;
pub use status::{Check, Report, State};

/// Seconds since the Unix epoch.
pub fn now() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}
