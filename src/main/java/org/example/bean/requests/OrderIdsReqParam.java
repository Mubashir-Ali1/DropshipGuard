package org.example.bean.requests;

import java.util.List;

/**
 * Several orders of one client, picked with the row checkboxes (e.g. to delete them together). The client comes
 * as the {@code clientId} request parameter; orders of another client are refused.
 */
public record OrderIdsReqParam(List<String> ids) {

    /** At most this many orders in one go. */
    public static final int MAX = 500;

    /** The ids without blanks and repeats, in the order sent; refused when there are none or too many. */
    public List<String> clean() {
        return clean("order");
    }

    /** As {@link #clean()}, naming the records in the messages ("purchase" → "Tick at least one purchase first."). */
    public List<String> clean(String noun) {
        List<String> out = ids == null ? List.of() : ids.stream()
                .filter(id -> id != null && !id.isBlank()).map(String::trim).distinct().toList();
        if (out.isEmpty()) {
            throw org.example.common.BusinessException.badRequest("Tick at least one " + noun + " first.");
        }
        if (out.size() > MAX) {
            throw org.example.common.BusinessException.badRequest("Delete at most " + MAX + " " + noun + "s at a time.");
        }
        return out;
    }
}
