package cms.gov.madie.measure.utils;

import gov.cms.madie.models.measure.DraftValueSetOverride;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;

public final class DraftValueSetOverrideUtil {

  private static final String URN_OID_PREFIX = "urn:oid:";
  private static final Pattern OID_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)+");

  private DraftValueSetOverrideUtil() {}

  public static String getValueSetIdentifier(DraftValueSetOverride override) {
    if (override == null) {
      return null;
    }
    String oid = removeUrnOidPrefix(StringUtils.trimToNull(override.getOid()));
    if (oid != null) {
      return oid.toLowerCase();
    }
    String url = StringUtils.trimToNull(override.getUrl());
    if (url == null) {
      return null;
    }
    String oidFromUrl = extractOid(url);
    return oidFromUrl != null ? oidFromUrl.toLowerCase() : url.toLowerCase();
  }

  public static String removeUrnOidPrefix(String oid) {
    if (StringUtils.startsWithIgnoreCase(oid, URN_OID_PREFIX)) {
      return StringUtils.trimToNull(oid.substring(URN_OID_PREFIX.length()));
    }
    return oid;
  }

  private static String extractOid(String value) {
    Matcher matcher = OID_PATTERN.matcher(value);
    String oid = null;
    while (matcher.find()) {
      oid = matcher.group();
    }
    return oid;
  }
}
