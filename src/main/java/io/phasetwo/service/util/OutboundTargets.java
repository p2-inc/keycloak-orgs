package io.phasetwo.service.util;

import com.google.common.base.Strings;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * Guard for server-side outbound requests that a <em>delegated</em> organization admin can trigger
 * (identity-provider metadata import, LDAP connection test). These actions make the Keycloak server
 * open a connection to a caller-supplied URL. A full realm admin ({@code manage-organizations}) is
 * trusted to reach internal hosts; a delegated org admin is not, so the target host must resolve to
 * a public address — otherwise the endpoint becomes a Server-Side Request Forgery primitive that can
 * reach loopback services, private networks, or the cloud instance-metadata endpoint
 * ({@code 169.254.169.254}).
 *
 * <p>This is a deny-list of non-public address ranges checked against the resolved host. It stops a
 * direct internal URL (the confirmed exploit). It does <strong>not</strong> defend against
 * DNS-rebinding or an HTTP redirect from a public host to an internal one, since the underlying fetch
 * re-resolves and follows redirects on its own; closing those requires a custom HTTP client and is
 * out of scope here.
 */
public final class OutboundTargets {

  private OutboundTargets() {}

  /**
   * Reject a caller-supplied outbound target that is not safe for a delegated org admin: a malformed
   * URL or disallowed scheme is a 400, and a host that resolves to a non-public (loopback, private,
   * link-local, unique-local, CGNAT or multicast) address is a 403.
   *
   * @param url the target URL supplied by the caller
   * @param allowedSchemes lower-case schemes permitted for this action (e.g. {@code http}/{@code
   *     https} for metadata import, {@code ldap}/{@code ldaps} for an LDAP test)
   */
  public static void requirePublicTarget(String url, Set<String> allowedSchemes) {
    if (Strings.isNullOrEmpty(url)) {
      throw new BadRequestException("A target URL is required");
    }
    URI uri;
    try {
      uri = new URI(url.trim());
    } catch (URISyntaxException e) {
      throw new BadRequestException("Malformed target URL");
    }
    String scheme = uri.getScheme();
    if (scheme == null || !allowedSchemes.contains(scheme.toLowerCase(Locale.ROOT))) {
      throw new ForbiddenException("Target URL scheme is not permitted for this action");
    }
    String host = uri.getHost();
    if (Strings.isNullOrEmpty(host)) {
      throw new BadRequestException("Target URL has no host");
    }
    InetAddress[] addresses;
    try {
      addresses = InetAddress.getAllByName(host);
    } catch (UnknownHostException e) {
      throw new ForbiddenException("Target host could not be resolved");
    }
    for (InetAddress address : addresses) {
      if (isNonPublic(address)) {
        throw new ForbiddenException(
            "Target host resolves to a non-public address and is not permitted for a delegated"
                + " organization admin");
      }
    }
  }

  /** @return true if the address is in a range that must not be reachable from a delegated admin. */
  static boolean isNonPublic(InetAddress address) {
    if (address.isLoopbackAddress()
        || address.isAnyLocalAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()) {
      return true;
    }
    byte[] bytes = address.getAddress();
    if (bytes.length == 4) {
      int first = bytes[0] & 0xff;
      int second = bytes[1] & 0xff;
      // 100.64.0.0/10 — carrier-grade NAT (RFC 6598), not caught by isSiteLocalAddress.
      return first == 100 && second >= 64 && second <= 127;
    }
    if (bytes.length == 16) {
      // fc00::/7 — IPv6 unique local addresses, not caught by isSiteLocalAddress.
      return (bytes[0] & 0xfe) == 0xfc;
    }
    return false;
  }
}
