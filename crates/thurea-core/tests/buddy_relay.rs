//! A buddy hears about a lockout through a real relay over UDP, and nothing else gets through.
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::time::Duration;
use thurea_core::buddy::{Alert, Buddy, Invite};
use thurea_core::buddynet::{self, Station};

#[test]
fn a_lockout_reaches_the_buddy_through_the_relay() {
    let port = std::net::UdpSocket::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port();
    let relay = format!("127.0.0.1:{port}");
    let stop = Arc::new(AtomicBool::new(false));
    let s = stop.clone();
    let bind = relay.parse().unwrap();
    std::thread::spawn(move || thurea_core::relay::serve(bind, &s, &mut |_| {}).unwrap());
    std::thread::sleep(Duration::from_millis(200));

    let hh = vec![5u8; 32];
    let b = Buddy { id: "00000000000000c1".into(), name: "Sam".into(), person: "Luke".into(), added: 1 };
    let now = thurea_core::now();
    let mut luke = Station::new("Laptop", now);
    luke.set_policy(Some(hh.clone()), vec![b.clone()], true, Some(relay.clone()), now);
    luke.note(Alert::Lockout { minutes: 10 }, now);
    let mut sam = Station::new("Sam's phone", now);
    sam.watch(&Invite::decode(&Invite::new(&b, &hh, &relay).encode()).unwrap(), now).unwrap();
    let (luke, sam) = (Arc::new(Mutex::new(luke)), Arc::new(Mutex::new(sam)));

    let (tx, rx) = mpsc::channel();
    for (st, tx) in [(luke.clone(), None), (sam.clone(), Some(tx))] {
        let stop = stop.clone();
        std::thread::spawn(move || {
            buddynet::run(st, &stop, &mut |h| { if let Some(t) = &tx { let _ = t.send(h.clone()); } }, &mut |_| {}).unwrap();
        });
    }
    let heard = rx.recv_timeout(Duration::from_secs(20)).expect("the buddy heard nothing");
    assert_eq!(heard.person, "Luke");
    assert_eq!(heard.note.alert, Alert::Lockout { minutes: 10 });
    // The adult's device sees it was delivered.
    let mut confirmed = false;
    for _ in 0..40 {
        std::thread::sleep(Duration::from_millis(250));
        if luke.lock().unwrap().outbox.pending.values().all(Vec::is_empty) {
            confirmed = true;
            break;
        }
    }
    stop.store(true, Ordering::Relaxed);
    assert!(confirmed, "the alert was never confirmed");
    assert!(rx.try_recv().is_err(), "heard once");
}
