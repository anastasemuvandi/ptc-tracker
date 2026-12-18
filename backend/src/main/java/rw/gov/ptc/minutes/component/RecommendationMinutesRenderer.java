package rw.gov.ptc.minutes.component;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;
import rw.gov.ptc.minutes.enums.RecommendationMinutesKind;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Minutes of recommendation for one decision, on the institution's minutes template: title, addressee,
 * date, subject, reference to the request, the session that decided, the committee's observations,
 * the recommendation with the vote, and the members' names, functions and signatures. Only the decided
 * item is written, so the document can go to the requester without the session's other business.
 */
@Component
public class RecommendationMinutesRenderer {

    private static final String ACCENT = "2E74B5";

    private static final Map<String, String> ROLES = Map.of("CHAIRPERSON", "Chairperson", "VICE_CHAIRPERSON",
            "Vice-Chairperson", "SECRETARY", "Secretary", "MEMBER", "Member");
    private static final Map<String, String> POSITIONS = Map.of("PROJECT_MANAGER", "Project Manager",
            "PROCUREMENT_SPECIALIST", "Procurement Specialist", "PROCUREMENT_OFFICER", "Procurement Officer",
            "ACTING_PM", "Acting Project Manager");
    private static final Map<String, String> TOR_RECOMMENDATIONS = Map.of(
            "AS_SUBMITTED", "The committee recommends the Terms of Reference as submitted.",
            "WITH_CHANGES", "The committee recommends the Terms of Reference with the changes below.",
            "RETURN_FOR_REVISION", "The committee returns the Terms of Reference for revision, for the reasons below.");
    private static final Map<String, String> TOR_CHECKLIST = Map.of(
            "SCOPE_DEFINED", "The scope is clearly defined",
            "SPECS_NEUTRAL", "Specifications are objective and neutral (no brand names unless \"or equivalent\")",
            "QUALIFICATION_PROPORTIONATE", "Qualification requirements are proportionate to the work",
            "NO_DISCRIMINATORY_CLAUSES", "No discouraging or discriminatory clauses",
            "CRITERIA_COMPLETE", "Evaluation criteria are complete and stated",
            "DELIVERABLES_TIMELINES", "Deliverables and timelines are defined",
            "ON_PLAN_BUDGET_AVAILABLE", "The tender is on the approved procurement plan with budget available");

    /**
     * {@code c}: header, attendance and quorum of the session (as for its minutes), {@code item} the decided
     * agenda item with its decision, and {@code request}: requestNumber, submittedOn, requesterName,
     * requesterPosition, title, tenderRef, fileNumber, issuedOn (all text).
     */
    public byte[] render(RecommendationMinutesKind kind, JsonNode c, JsonNode item, Map<String, String> request,
                         byte[] template, MinutesDocxRenderer.Style style) throws IOException {
        XWPFDocument doc = MinutesDocxRenderer.open(template, style, c.path("header").path("institutionName").asText(""),
                MinutesContentBuilder.DISCLAIMER);
        Writer w = new Writer(doc, style);
        switch (kind) {
            case TOR_REVIEW -> w.torReview(c, item, request);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.write(out);
        doc.close();
        return out.toByteArray();
    }

    private static final class Writer {
        private final XWPFDocument doc;
        private final MinutesDocxRenderer.Style style;

        Writer(XWPFDocument doc, MinutesDocxRenderer.Style style) {
            this.doc = doc;
            this.style = style;
        }

        void torReview(JsonNode c, JsonNode item, Map<String, String> r) {
            JsonNode h = c.path("header");
            JsonNode d = item.path("decision");
            title("MINUTES OF RECOMMENDATION: REVIEW OF THE TERMS OF REFERENCE");
            centered(r.get("title"));
            String position = POSITIONS.get(r.get("requesterPosition"));
            para("To: " + r.get("requesterName") + (position == null ? "" : ", " + position), false);
            para("Date: " + r.get("issuedOn"), false);
            subject("Recommendation on the Terms of Reference for " + r.get("title"));

            para("Reference is made to request " + r.get("requestNumber") + " of " + r.get("submittedOn")
                    + ", asking the " + h.path("committeeName").asText() + " to review the Terms of Reference for "
                    + quoted(r.get("title"))
                    + (blank(r.get("tenderRef")) ? "" : " (tender reference " + r.get("tenderRef") + ")")
                    + ", registered as file " + r.get("fileNumber") + ".", false);
            JsonNode q = c.path("quorum");
            para("The committee reviewed the Terms of Reference in its "
                    + ("EXTRAORDINARY".equals(h.path("kind").asText()) ? "extraordinary" : "ordinary") + " session "
                    + h.path("sessionNumber").asText() + " held on " + h.path("date").asText() + " at "
                    + h.path("time").asText() + (blank(h.path("location").asText()) ? "" : ", " + h.path("location").asText())
                    + ". " + q.path("present").asInt() + " of " + q.path("committeeSize").asInt() + " members were present"
                    + (q.has("required") ? "; the quorum of " + q.path("required").asInt() + " was "
                    + (q.path("met").asBoolean() ? "met." : "NOT met.") : "."), false);

            // What the committee found: the Secretary's minutes of each activity, then the review checklist.
            List<String> observations = new java.util.ArrayList<>();
            for (JsonNode a : item.path("activities")) {
                String text = a.path("minutes").asText("");
                if (blank(text)) {
                    text = a.path("note").asText("");
                }
                if (!blank(text)) {
                    observations.add(text);
                }
            }
            JsonNode checklist = item.path("analysis").path("checklist");
            if (!observations.isEmpty() || checklist.size() > 0) {
                heading("Observations");
                for (String o : observations) {
                    for (String line : o.split("\\R")) {
                        para(line, false);
                    }
                }
                if (checklist.size() > 0) {
                    XWPFTable t = table(List.of("Point reviewed", "Finding", "Note"));
                    for (JsonNode x : checklist) {
                        String code = x.path("itemCode").asText();
                        row(t, TOR_CHECKLIST.getOrDefault(code, MinutesDocxRenderer.Writer.humanise(code)),
                                answer(x.path("answer").asText()), x.path("note").asText(""));
                    }
                }
            }

            heading("Recommendation");
            String code = d.path("recommendationCode").asText();
            para(TOR_RECOMMENDATIONS.getOrDefault(code, MinutesDocxRenderer.Writer.humanise(code)), true);
            for (String line : d.path("recommendationText").asText("").split("\\R")) {
                para(line, false);
            }
            para("Adopted with " + d.path("votesFor").asInt() + " vote(s) for, " + d.path("votesAgainst").asInt()
                    + " against and " + d.path("votesAbstained").asInt() + " abstention(s)"
                    + (item.path("notVoted").size() > 0 ? "; " + item.path("notVoted").size() + " member(s) did not vote." : "."), false);

            signatures(c, h.path("committeeCode").asText());
        }

        /** Names, function and signature of every member: blank to sign when present, otherwise why absent. */
        private void signatures(JsonNode c, String committeeCode) {
            XWPFParagraph spacer = doc.createParagraph();
            spacer.setSpacingBefore(240);
            XWPFTable t = table(List.of("NAMES", "FUNCTION", "SIGNATURE"));
            for (JsonNode a : c.path("attendance")) {
                String role = ROLES.getOrDefault(a.path("role").asText(), a.path("role").asText());
                String status = a.path("status").asText();
                String signature = switch (status) {
                    case "PRESENT" -> "";
                    case "ON_LEAVE" -> "On leave";
                    case "ABSENT_WITH_PERMISSION" -> "Absent with permission";
                    default -> "Absent";
                };
                XWPFTableRow r = row(t, a.path("fullName").asText(), role + " – " + committeeCode, signature);
                r.setHeight(560);
            }
        }

        private static String answer(String a) {
            return switch (a) {
                case "YES" -> "Yes";
                case "NO" -> "No";
                case "NA", "NOT_APPLICABLE" -> "Not applicable";
                default -> MinutesDocxRenderer.Writer.humanise(a);
            };
        }

        // ------------------------------------------------------------ helpers

        private void title(String text) {
            XWPFParagraph p = doc.createParagraph();
            p.setAlignment(ParagraphAlignment.CENTER);
            p.setSpacingBefore(120);
            XWPFRun r = MinutesDocxRenderer.run(p, text, false, style.fontSize() + 5, style);
            r.setColor(ACCENT);
            r.setUnderline(UnderlinePatterns.SINGLE);
        }

        private void centered(String text) {
            XWPFParagraph p = doc.createParagraph();
            p.setAlignment(ParagraphAlignment.CENTER);
            p.setSpacingAfter(240);
            MinutesDocxRenderer.run(p, text, true, style.fontSize() + 1, style);
        }

        private void subject(String text) {
            XWPFParagraph p = doc.createParagraph();
            p.setSpacingBefore(200);
            p.setSpacingAfter(120);
            XWPFRun label = MinutesDocxRenderer.run(p, "Subject:", false, style.fontSize() + 3, style);
            label.setColor(ACCENT);
            label.setUnderline(UnderlinePatterns.SINGLE);
            XWPFRun rest = MinutesDocxRenderer.run(p, " " + text, false, style.fontSize() + 3, style);
            rest.setColor(ACCENT);
        }

        private void heading(String text) {
            XWPFParagraph p = doc.createParagraph();
            p.setSpacingBefore(200);
            XWPFRun r = MinutesDocxRenderer.run(p, text, true, style.fontSize() + 1, style);
            r.setColor(ACCENT);
        }

        private void para(String text, boolean bold) {
            XWPFParagraph p = doc.createParagraph();
            p.setSpacingAfter(120);
            MinutesDocxRenderer.run(p, text, bold, style.fontSize(), style);
        }

        private XWPFTable table(List<String> headers) {
            XWPFTable t = doc.createTable(1, headers.size());
            t.setWidth("100%");
            XWPFTableRow r = t.getRow(0);
            for (int i = 0; i < headers.size(); i++) {
                cell(r, i, headers.get(i), true);
            }
            return t;
        }

        private XWPFTableRow row(XWPFTable t, String... values) {
            XWPFTableRow r = t.createRow();
            for (int i = 0; i < values.length; i++) {
                cell(r, i, values[i], false);
            }
            return r;
        }

        private void cell(XWPFTableRow r, int i, String text, boolean bold) {
            var cell = r.getCell(i);
            XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
            MinutesDocxRenderer.run(p, text, bold, style.fontSize(), style);
        }

        private static String quoted(String s) {
            return "“" + s + "”";
        }

        private static boolean blank(String s) {
            return s == null || s.isBlank();
        }
    }
}
