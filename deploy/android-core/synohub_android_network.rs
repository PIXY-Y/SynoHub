#[cfg(any(target_os = "android", test))]
use std::ffi::OsStr;

#[cfg(any(target_os = "android", test))]
#[derive(Debug, PartialEq, Eq)]
enum NetworkBinding {
    SystemDefault,
    Bound,
    InvalidHandle,
    Denied(i32),
}

#[cfg(any(target_os = "android", test))]
fn bind_requested_network(
    requested: Option<&OsStr>,
    bind: impl FnOnce(u64) -> Result<(), i32>,
) -> NetworkBinding {
    let Some(requested) = requested else {
        return NetworkBinding::SystemDefault;
    };
    let Some(handle) = requested
        .to_str()
        .and_then(|raw| raw.parse::<u64>().ok())
        .filter(|handle| *handle != 0)
    else {
        return NetworkBinding::InvalidHandle;
    };
    match bind(handle) {
        Ok(()) => NetworkBinding::Bound,
        Err(errno) => NetworkBinding::Denied(errno),
    }
}

#[cfg(target_os = "android")]
#[link(name = "android")]
unsafe extern "C" {
    fn android_setprocnetwork(network: u64) -> std::ffi::c_int;
}

#[cfg(target_os = "android")]
pub fn initialize() -> bool {
    use std::io::Write;

    const EIO: i32 = 5;
    const EINVAL: i32 = 22;
    let requested = std::env::var_os("SYNOHUB_DIRECT_NETWORK_HANDLE");
    let binding = bind_requested_network(requested.as_deref(), |handle| {
        // Public NDK API. This independent EasyTier executable has its own
        // process network and DNS selection. Android enforces VPN policy.
        // SAFETY: the argument is a scalar net_handle_t, not a pointer.
        if unsafe { android_setprocnetwork(handle) } == 0 {
            Ok(())
        } else {
            Err(std::io::Error::last_os_error().raw_os_error().unwrap_or(EIO))
        }
    });
    match binding {
        NetworkBinding::SystemDefault => return true,
        NetworkBinding::Bound => println!("SYNOHUB_DIRECT_NETWORK_BOUND"),
        NetworkBinding::Denied(errno) => println!("SYNOHUB_DIRECT_NETWORK_DENIED:{errno}"),
        NetworkBinding::InvalidHandle => println!("SYNOHUB_DIRECT_NETWORK_DENIED:{EINVAL}"),
    }
    let _ = std::io::stdout().flush();
    binding == NetworkBinding::Bound
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn omitted_handle_uses_os_default_without_binding() {
        assert_eq!(
            bind_requested_network(None, |_| panic!("must not select a network")),
            NetworkBinding::SystemDefault,
        );
    }

    #[test]
    fn invalid_opt_in_fails_closed() {
        for raw in ["", "0", "-1", "bad", "18446744073709551616"] {
            assert_eq!(
                bind_requested_network(Some(OsStr::new(raw)), |_| panic!("invalid handle")),
                NetworkBinding::InvalidHandle,
            );
        }
    }

    #[test]
    fn full_handle_is_passed_to_android_and_denial_has_no_fallback() {
        let handle = u64::MAX;
        let raw = handle.to_string();
        for (android_result, expected) in [
            (Ok(()), NetworkBinding::Bound),
            (Err(13), NetworkBinding::Denied(13)),
            (Err(101), NetworkBinding::Denied(101)),
        ] {
            assert_eq!(
                bind_requested_network(Some(OsStr::new(&raw)), |received| {
                    assert_eq!(received, handle);
                    android_result
                }),
                expected,
            );
        }
    }
}
