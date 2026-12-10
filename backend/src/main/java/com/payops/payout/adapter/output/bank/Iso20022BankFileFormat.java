package com.payops.payout.adapter.output.bank;

import com.payops.payout.adapter.input.web.Pain001Writer;
import com.payops.payout.application.port.input.PayoutBatchUseCase.ExportData;
import com.payops.payout.application.port.output.BankFileFormat;
import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * pain.001.001.09 out (shared with the console export) and pain.002 (any 001.001.x version) in.
 * The parser matches local element names, so the namespace version does not matter, and has DTDs and
 * external entities switched off (XXE).
 */
@Component
class Iso20022BankFileFormat implements BankFileFormat {

    @Override
    public String messageId(ExportData data, Instant now) {
        return Pain001Writer.messageId(data, now);
    }

    @Override
    public byte[] pain001(ExportData data, Instant now, String messageId) {
        return Pain001Writer.write(data, now, messageId);
    }

    @Override
    public StatusReport parsePain002(byte[] content) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        String originalMessageId = null;
        String groupStatus = null;
        String groupReason = null;
        boolean sawReport = false;
        List<TransactionStatus> transactions = new ArrayList<>();
        Deque<String> path = new ArrayDeque<>();
        String e2e = null, status = null, reason = null, info = null, ref = null;
        try {
            XMLStreamReader r = factory.createXMLStreamReader(new ByteArrayInputStream(content));
            while (r.hasNext()) {
                int event = r.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = r.getLocalName();
                    path.push(name);
                    if ("CstmrPmtStsRpt".equals(name)) {
                        sawReport = true;
                    } else if ("TxInfAndSts".equals(name)) {
                        e2e = status = reason = info = ref = null;
                    }
                } else if (event == XMLStreamConstants.CHARACTERS && !r.isWhiteSpace() && !path.isEmpty()) {
                    String text = r.getText().trim();
                    String name = path.peek();
                    boolean inTx = path.contains("TxInfAndSts");
                    boolean inGroup = path.contains("OrgnlGrpInfAndSts");
                    if (inTx) {
                        switch (name) {
                            case "OrgnlEndToEndId" -> e2e = text;
                            case "TxSts" -> status = text;
                            case "Cd" -> { if (path.contains("Rsn") && reason == null) reason = text; }
                            case "AddtlInf" -> info = info == null ? text : info + " " + text;
                            case "AcctSvcrRef", "ClrSysRef" -> { if (ref == null) ref = text; }
                            default -> { }
                        }
                    } else if (inGroup) {
                        switch (name) {
                            case "OrgnlMsgId" -> originalMessageId = text;
                            case "GrpSts" -> groupStatus = text;
                            case "Cd" -> { if (path.contains("Rsn") && groupReason == null) groupReason = text; }
                            default -> { }
                        }
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = path.pop();
                    if ("TxInfAndSts".equals(name) && e2e != null) {
                        transactions.add(new TransactionStatus(e2e, status, reason, info, ref));
                    }
                }
            }
            r.close();
        } catch (XMLStreamException e) {
            throw new IllegalArgumentException("Malformed XML: " + e.getMessage());
        }
        if (!sawReport) {
            throw new IllegalArgumentException("Missing CstmrPmtStsRpt");
        }
        return new StatusReport(originalMessageId, groupStatus, groupReason, List.copyOf(transactions));
    }
}
