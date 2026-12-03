-- A2 bidders are recorded in ranked order and the system derives result and
-- rank from that order, so a bidder recorded by mistake must be removable
-- while the stage is in progress (the service checks this and audits it;
-- later ranks move up).
GRANT DELETE ON bidder_result TO ptc_app;
