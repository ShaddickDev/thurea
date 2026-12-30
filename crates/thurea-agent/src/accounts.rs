//! Children's accounts on this computer, once a minute (from the service): count each child
//! account's active session time, close blocked programs, lock the session at bedtime, while
//! paused, when the day's time is used up and on "Lock now", and report the day to the parents.
//!
//! The decisions come from `thurea_core::desktop`; this only reads the computer's state and
//! acts on it. `thurea family check` shows what it would do without doing anything.

use crate::{config, platform};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use thurea_core::desktop::{self, SESSION};
use thurea_core::screen::{Clock, UsageReport, Used};
use thurea_core::policy::write_atomic;
use thurea_core::Policy;

#[derive(Serialize, Deserialize, Default)]
struct State {
    day: String,
    /// user → minutes today (session and programs).
    used: BTreeMap<String, Used>,
    /// user → last "Lock now" count acted on.
    lock_seen: BTreeMap<String, u64>,
}

fn state_path() -> std::path::PathBuf {
    config::state_dir().join("child-accounts.json")
}

/// The accounts here that follow a child's rules: those a parent gave to a child, and on a
/// computer that is a child's own device, every other standard account too. (An administrator
/// can't be held; they count only when there is no standard account, so the parents are told.)
pub fn held(device: &str, policy: &Policy) -> Vec<(String, String)> {
    let mapped = desktop::child_accounts(policy, device);
    let Some((child, _)) = policy.family.child_of(device) else { return mapped };
    with_others(mapped, &child, platform::accounts(), platform::is_admin_account)
}

fn with_others(mut mapped: Vec<(String, String)>, child: &str, all: Vec<String>, admin: impl Fn(&str) -> bool) -> Vec<(String, String)> {
    let others: Vec<String> = all.into_iter().map(|u| u.to_ascii_lowercase()).filter(|u| !mapped.iter().any(|(m, _)| m == u)).collect();
    let (admins, standard): (Vec<String>, Vec<String>) = others.into_iter().partition(|u| admin(u));
    let add = if standard.is_empty() && mapped.is_empty() { admins } else { standard };
    mapped.extend(add.into_iter().map(|u| (u, child.to_string())));
    mapped
}

/// One minute's work. `act`: false = only say what would happen (and change nothing).
/// Returns (usage reports for the parents, what was done / would be done, problems).
pub fn tick(device: &str, policy: &Policy, act: bool) -> (Vec<UsageReport>, Vec<String>, Vec<String>) {
    let (mut reports, mut done, mut problems) = (Vec::new(), Vec::new(), Vec::new());
    let mapped = held(device, policy);
    if mapped.is_empty() {
        return (reports, done, problems);
    }
    let mut st: State = std::fs::read_to_string(state_path()).ok().and_then(|s| serde_json::from_str(&s).ok()).unwrap_or_default();
    let clock = platform::local_clock().map(|(day, minute)| Clock { now: thurea_core::now(), day, minute });
    if let Some(c) = &clock {
        if st.day != c.day {
            st.day = c.day.clone();
            st.used.clear();
        }
    }
    let sessions = platform::sessions();
    for (user, child) in mapped {
        if platform::is_admin_account(&user) {
            problems.push(format!("{user} ({child}'s account) is an administrator: Thurea can't hold it — make it a standard account"));
        }
        let mine: Vec<&desktop::Session> = sessions.iter().filter(|s| s.user.eq_ignore_ascii_case(&user)).collect();
        let active = mine.iter().any(|s| s.active);
        let running = platform::running(&user);
        let programs: Vec<String> = running.iter().map(|(_, p)| p.clone()).collect();
        let used = st.used.entry(user.clone()).or_default();
        if active && act {
            *used.entry(SESSION.into()).or_default() += 1;
            let mut seen = std::collections::BTreeSet::new();
            for p in &programs {
                if desktop::catalog_program(p).is_some() && seen.insert(p.clone()) {
                    *used.entry(p.rsplit(['/', '\\']).next().unwrap_or(p).to_ascii_lowercase()).or_default() += 1;
                }
            }
        }
        let plan = desktop::desktop_plan(policy, device, &user, &programs, used, clock.as_ref(), 0);
        for (p, why) in &plan.close {
            done.push(format!("close {p} for {user} ({})", serde_json::to_string(why).unwrap_or_default()));
            if act {
                platform::close(&user, p);
            }
        }
        // Lock: bedtime / paused / time's up (while the session is in use), or "Lock now".
        // (By account: a child can have two here. Thurea 1.1.9 and older kept it by child.)
        let seen = st.lock_seen.get(&user).or_else(|| st.lock_seen.get(&child)).copied();
        let lock_now = seen.is_some_and(|s| plan.lock_seq > s);
        if (plan.lock.is_some() && active) || lock_now {
            for s in mine.iter().filter(|s| s.active || lock_now) {
                done.push(format!("lock {user}'s session {} ({})", s.id, plan.lock.as_ref().map_or("lock now".into(), |w| serde_json::to_string(w).unwrap_or_default())));
                if act {
                    platform::lock_session(&s.id);
                }
            }
        }
        if act {
            st.lock_seen.insert(user.clone(), plan.lock_seq);
        }
        if let (Some(c), Some(sum)) = (&clock, &plan.screen) {
            let mut top: Vec<(String, String, u32)> = used.iter().filter(|(k, _)| k.as_str() != SESSION).map(|(k, m)| {
                let label = desktop::catalog_program(k).map_or(k.clone(), |e| e.label.to_string());
                (k.clone(), label, *m)
            }).collect();
            top.sort_by(|a, b| b.2.cmp(&a.2));
            top.truncate(6);
            reports.push(UsageReport { device: device.into(), child: child.clone(), day: c.day.clone(), used: sum.used, allowed: sum.allowed, top, at: c.now });
        }
    }
    if act {
        let _ = std::fs::create_dir_all(config::state_dir());
        let _ = write_atomic(&state_path(), serde_json::to_string(&st).unwrap().as_bytes());
    }
    (reports, done, problems)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_childs_own_computer_holds_its_standard_accounts() {
        let admin = |u: &str| u == "dad";
        let all = || vec!["Dad".to_string(), "sam".into(), "guest2".into()];
        let sam = |u: &str| (u.to_string(), "Sam".to_string());
        assert_eq!(with_others(vec![], "Sam", all(), admin), [sam("sam"), sam("guest2")]);
        let alex = ("sam".to_string(), "Alex".to_string());
        assert_eq!(with_others(vec![alex.clone()], "Sam", all(), admin), [alex, sam("guest2")], "a parent's own choice stays");
        // Only an administrator: listed, so the parents hear it can't be held.
        assert_eq!(with_others(vec![], "Sam", vec!["dad".into()], admin), [sam("dad")]);
    }
}
