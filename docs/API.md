# PTC Tracker — HTTP API contract

Base path `/api`. JSON, camelCase. UUIDs are canonical lowercase strings and
**opaque** to clients. Dates `YYYY-MM-DD` (Africa/Kigali calendar dates);
instants ISO-8601 UTC. Money: `{ "amount": "123456.00", "currency": "RWF" }`
where a field is monetary, or a decimal string plus a sibling currency field.

## Conventions

* `Authorization: Bearer <access token>` on every call except auth bootstrap.
* Every authenticated `POST/PUT/PATCH/DELETE` under `/api/` (except
  `/api/auth/**` and multipart uploads) **must** carry
  `Idempotency-Key: <client-generated UUID>`. Reuse the same key when
  retrying the same logical action; a replay returns the original response
  with `Idempotent-Replay: true`.
* Errors: `{ "code": "…", "message": "English fallback", "params": {…} }`.
  The client translates `errors.<code>` with `params`.
  * `400` validation / malformed UUID (`invalid_uuid`)
  * `401` `auth.invalid_token` (refresh and retry once), `auth.step_up_required`
    (prompt for TOTP/password, call `/api/auth/step-up`, retry with the same
    idempotency key)
  * `403` forbidden, `read_only`
  * `409` `concurrent_modification` (reload), `constraint.<name>`
  * `422` configured rule blocks the action (`params` explain)
* Optimistic locking: mutable resources return `version`; updates send it back.
* Committee officer rights. Where this document says "officer", it means the
  **acting Chairperson** (403 `committee.acting_chair_required`): the
  Chairperson (always, even while a delegation runs); the Vice-Chairperson or
  Secretary the Chairperson delegated to for today (a day, a period or open-ended) (`/api/committees/{id}/delegations`); with no Chairperson seated,
  the Vice-Chairperson, and with neither, the Secretary. **Secretarial work**
  (attendance marks, agenda items add/remove/reorder, carry-over, activity
  options/records/minutes, session minutes, a request's signed minutes) is the
  Secretary's or the acting Chairperson's (403 `committee.secretarial_required`).
  Officer *views* (full declarations, dashboards, exports) stay open to all three
  officers.

## Auth (`auth.internal`)

| Method | Path | Body → Response |
|---|---|---|
| GET | `/.well-known/jwks.json` | JWKS |
| POST | `/api/auth/login` | `{email,password}` → `{status:"OK",accessToken,expiresIn}` + refresh cookie, or `{status:"MFA_REQUIRED"\|"MFA_ENROLMENT_REQUIRED", challenge}` |
| POST | `/api/auth/mfa/verify` | `{challenge, code \| recoveryCode}` → tokens |
| POST | `/api/auth/mfa/enrol/start` | `{challenge?}` (or bearer) → `{secret, otpauthUri}` |
| POST | `/api/auth/mfa/enrol/confirm` | `{challenge?, code}` → `{recoveryCodes[], accessToken?}` |
| GET | `/api/auth/mfa/status` | → `{enrolled, required, recoveryCodesRemaining}` |
| POST | `/api/auth/refresh` | header `X-PTC-Client: web`, cookie → `{accessToken,expiresIn}` (rotates cookie) |
| POST | `/api/auth/logout` | header `X-PTC-Client: web` → 204 |
| POST | `/api/auth/step-up` | `{code}` or `{password}` (no MFA) → `{verifiedAt}` |
| POST | `/api/auth/invitations/accept` | `{token,password}` → 204 |
| POST | `/api/auth/password/forgot` | `{email}` → 202 |
| POST | `/api/auth/password/reset` | `{token,password}` → 204 |
| POST | `/api/auth/password/change` | `{currentPassword,newPassword}` → 204 |

Access-token claims: `iss, sub, aud, iat, nbf, exp, jti, institution_id,
roles[], committees[{committee_id, role}], token_version, sid, amr`.

## Identity, institution, configuration

| Method | Path | Notes |
|---|---|---|
| GET/PUT | `/api/me` | profile, `roles`, `committees[{committeeId,name,code,role,membershipId,termEnd}]`, `institution` |
| GET | `/api/users` | institution users (`roles[]`, `isProcurementOfficer`, `officeHolderCode`, `status`, `requesterCategory`, `requesterPosition`, `financingAgency`, `accessFrom`, `accessUntil`) |
| POST | `/api/users` | invite `{email,fullName,jobTitle,officeHolderCode,procurementOfficer,locale,roles[],requesterCategory?,requesterPosition?,requesterAgency?,accessFrom?,accessUntil?}`. INSTITUTION_ADMIN: any institution role except REQUESTER. Project staff (role REQUESTER: consultants, or Government of Rwanda employees) are registered by the CBM only, with roles exactly `[REQUESTER]`, no office, not a procurement officer; otherwise 403 `user.cbm_requesters_only`. With role REQUESTER: `requesterPosition` PROJECT_MANAGER, PROCUREMENT_SPECIALIST, PROCUREMENT_OFFICER or ACTING_PM (400 `user.requester_position_required`); `requesterAgency` an active agency code (400 `user.requester_agency_required`, `contract.invalid_financing_agency`); under an employees-only agency the position is PROCUREMENT_OFFICER or PROCUREMENT_SPECIALIST (400 `user.position_not_for_agency`, also on the requester-access calls); `requesterCategory` SHORT_TERM (needs `accessUntil`) or LONG_TERM; `accessFrom` defaults to today. 400 `user.requester_category_required`, `user.access_until_required`; 422 `user.access_until_past`, `user.access_until_before_from` |
| PUT | `/api/users/{id}/requester-access` | CBM `{category, accessFrom?, accessUntil?, position?, financingAgency?}`: the access period, position and financing agency (others: 403 `user.requesters_cbm_only`). Before `accessFrom` request calls answer 403 `request.access_not_started`; short-term access ends automatically after `accessUntil` (daily job: the REQUESTER role is removed, and the account disabled if it had no other role and no committee seat) |
| POST | `/api/users/{id}/requester` | CBM `{category, accessFrom?, accessUntil?, position, financingAgency}`: gives an existing account request access (position and agency required if it has none) (sets the period, adds REQUESTER). A requester-only account disabled when its access ended is reactivated; any other disabled account: 422 `user.disabled` |
| DELETE | `/api/users/{id}/requester` | CBM: ends request access now (REQUESTER removed; account disabled if no other role and no seat). 422 `user.not_requester` |
| PUT | `/api/users/{id}` · `/roles` · `/status` | admin edits; `/roles` cannot add or remove REQUESTER (403 `user.requesters_cbm_only`) |
| POST | `/api/users/{id}/resend-invitation` · `/reset-mfa` | admin; the CBM may resend the invitation of a requester-only account |
| GET/PUT | `/api/institution` | settings, minutes letterhead/font, `holidayOverride` |
| POST/GET | `/api/institution/minutes-template` | multipart `.docx` upload / download |
| GET | `/api/config?at=` | resolved snapshot `{resolvedAt, values{}, sources{key:{scope,effectiveFrom}}}` |
| GET | `/api/config/{key}/history` | all versions |
| POST | `/api/config` | `{key,value,effectiveFrom,reason,legalReference,scope:"INSTITUTION"\|"PLATFORM"}` |
| GET/POST/DELETE | `/api/holidays?year=` | `{date,name,kind:"ADD"\|"REMOVE",scope}` |
| GET | `/api/audit?entityId&actorId&action&before&limit` | READ_ONLY / admin / CBM |
| GET | `/api/platform/metrics` | PLATFORM_ADMIN — operational counts only |
| POST | `/api/platform/institutions` | create institution + invite first admin |
| GET | `/api/platform/institutions/{id}/admins` | PLATFORM_ADMIN → `[{id,fullName,email,status,mfaEnrolled}]` (institution administrators only) |
| POST | `/api/platform/institutions/{id}/admins/{userId}/reset-mfa` | PLATFORM_ADMIN, step-up (act `MFA_RESET`) → 204; ends the user's sessions. 404 if the user is not in that institution; 422 `platform.not_institution_admin` |

## Requests (requesters submit; officers accept or return)

Request types come from `request.types` (default C, D, H). Numbers are `REQ-<year>/<nnnn>`.

| Method | Path | Notes |
|---|---|---|
| GET | `/api/requests/mine` | requester's own `[{id,requestNumber,itemType,title,status,contractRef,tenderRef,submittedAt,decidedAt,createdAt,requesterName,committeeId,committeeCode,committeeName,documentCount,fileNumber,fileStage,nextSessionNumber,nextSessionAt,lastMessageKind}]` |
| GET | `/api/requests/inbox?status` | officers see the requests addressed to their committee (and older ones naming none); the CBM and readers of all committees see every one; never drafts |
| GET | `/api/requests/committees` | REQUESTER: the institution's tender committees in service (active, period started) `[{id,code,name,chairpersonName}]` to address a request to |
| GET | `/api/requests/extension-grounds` | REQUESTER: the ground codes of `extension.grounds` an extension (D) request may give |
| POST | `/api/requests` | REQUESTER `{itemType,title,description,contractId?,tenderRef?,committeeId?,requestedCompletionDate?,extensionGround?}` (`requestedCompletionDate`, `extensionGround`: D only, cleared for other types; the description is the details of the ground; unknown ground 400 `request.invalid_ground`; a D request is submitted and accepted only with both, 400 `request.extension_date_required` / `request.extension_ground_required`, and a date after the contract's current completion date, 422 `request.extension_date_not_later`; the detail adds `contractCompletionDate`) (`contractId`: C/D only, ignored for other types; one of the consultant's financing agency's contracts, 400 `request.invalid_contract`; its reference is copied to `contractRef`; C/D cannot be submitted without one, 400 `request.contract_required`) (the tender committee chosen to respond; 400 `request.invalid_committee` if not an active committee) → DRAFT; types from `request.types` (default B, C, D, H). 400 `request.invalid_type`, `request.invalid`, `request.contract_ref_required`; 403 `request.access_ended` |
| GET | `/api/requests/{id}` | requester, or a reviewer of the addressed committee once submitted: request + `committeeId,committeeCode,committeeName` + `documents[]` (`messageId` when added in answer to an ask) + `file{id,fileNumber,stage,committeeCode,nextSession}` + `messages[{id,kind,message,createdAt,authorName,fromRequester}]` + `exchange{state: COMMITTEE\|REQUESTER_REPLY\|REQUESTER_DECISION\|OFFICER_ANSWER\|DONE, lastKind, openAskId, recommendationIssued}` (null before acceptance) |
| PUT | `/api/requests/{id}` | requester, DRAFT/RETURNED; 422 `request.not_editable` |
| POST | `/api/requests/{id}/documents` | multipart `file`; requester, DRAFT/RETURNED, or while the committee's clarification or documents request is open (the document then belongs to that ask; removable until the reply is sent); formats `request.documentTypes` (content checked against the declared type), size `request.maxDocumentBytes`, count `request.maxDocuments`. 422 `request.document_type`, `request.document_too_large`, `request.too_many_documents` |
| GET · DELETE | `/api/requests/{id}/documents/{docId}` | download (requester or reviewer) · remove (requester, DRAFT/RETURNED) |
| POST | `/api/requests/{id}/submit` | needs a committee (400 `request.committee_required`, 422 `request.committee_inactive`); notifies that committee's officers only. `{declarationConfirmed:true}` (no bid documents, bidder submissions or prices; required only when documents are attached); needs `request.minDocuments`, except for types in `request.documentsOptionalTypes` (default B, ToR / tender document review). The request detail carries `documentsRequired`. Notifies committee officers |
| POST | `/api/requests/{id}/withdraw` | requester, before acceptance |
| POST | `/api/requests/{id}/accept` | officer of the committee the requester chose (`committeeId` optional; any other: 422 `request.other_committee`; only a request naming no committee takes it from the officer) `{committeeId?, procurementOfficerId?, targetDate?, title?}` → registers the file (its contract is the one the requester chose, for C/D; older requests that typed a reference: the registered one matching it, or none) (H: referral = request number and description) and notifies the requester. D: also records the file's extension request from the request (date, ground, description as details), received on the date of acceptance |
| POST | `/api/requests/{id}/schedule` | officer of the session's committee `{sessionId, procurementOfficerId?, activities?}`: accepts the request as a file of that committee and puts it on the session agenda in one transaction (agenda and activity errors as for `POST /api/sessions/{id}/agenda`; nothing is kept if either step fails) |
| POST | `/api/requests/{id}/return` | officer of the addressed committee `{reason}` → RETURNED; requester may edit and submit again |
| POST | `/api/requests/{id}/messages` | the exchange once the request is a file `{kind, message?, declarationConfirmed?}`. Officers of the request's committee: `CLARIFICATION_NEEDED` (message required) or `DOCUMENTS_NEEDED`, without a vote and only until the decision is issued (then 422 `request.decision_issued`) → file stage `AWAITING_REQUESTER`; `DECISION` (optional covering note) sends the file's issued decision as voted, only once there is one (422 `request.recommendation_not_issued`) and its signed minutes are attached (422 `request.minutes_required`; they are then fixed and visible to the requester) → `SENT_TO_REQUESTER`, and an amendment or extension takes effect according to the recommendation. `APPROVED` / `NOT_APPROVED` appear only on earlier messages and can no longer be sent (400 `request.message_kind`). In the request detail, a `DECISION` message carries `decision{itemType,recommendationCode,recommendationText,votesFor,votesAgainst,votesAbstained,issuedAt,sessionNumber,sessionAt}`, and `exchange.issuedDecision` is the decision to send (null before); `ANSWER` to a requester's question. Requester: `REPLY` to an ask (text, or documents uploaded meanwhile with `POST …/documents`, which then need the declaration; `DOCUMENTS_NEEDED` needs ≥ 1) → `UNDER_REVIEW`; `QUESTION` about the outcome; `ACCEPTED` → `CLOSED`. Out of turn: 409 `request.not_your_turn`; 400 `request.message_kind`, `request.message_required` |
| POST | `/api/requests/{id}/minutes` | officer of the request's committee, once its decision is issued and before it is sent: multipart `file` + `declarationConfirmed=true` (no bid documents, bidder submissions or prices; 400 `request.declaration_required`), the **signed minutes** of the session that took the decision; formats and size as request documents. One copy at a time (422 `request.minutes_attached`); otherwise 422 `request.minutes_not_now`. Shown to reviewers as `exchange.pendingMinutes{id,fileName,sizeBytes,uploadedAt,uploadedByName}` |
| POST | `/api/requests/{id}/minutes/generate` | officer, same moment as an upload: the system generates the **minutes of recommendation** for the issued decision on the institution's minutes template (.docx: title, addressee — the requester and position —, date, subject, reference to the request and file, the session and quorum, the observations from the activities' minutes and the checklist, the recommendation with its text and vote, and a Names / Function / Signature table of the members, absent ones marked) and attaches them (`source: GENERATED`; uploads are `UPLOADED`). One layout per kind of item; so far type B (ToR / tender document review report). Other types: 422 `minutes.generation_unsupported` `{itemType}`; the request detail says so with `exchange.canGenerateMinutes`. 422 `request.minutes_attached`, `request.minutes_not_now` |
| DELETE | `/api/requests/{id}/minutes/{minutesId}` | officer, before the decision is sent → 204 |
| GET | `/api/requests/{id}/minutes/{minutesId}` | download: the committee's reviewers; the requester only once sent with the decision (the `DECISION` message carries `minutes{id,fileName,sizeBytes,uploadedAt}`) |
| GET | `/api/files/{fileId}/request` | the request behind a file with its documents and `signedMinutes[{id,fileName,sizeBytes,uploadedAt,uploadedByName,sentAt,sessionNumber}]` (`sentAt` null while attached but not sent) (204 when none) |
| GET | `/api/files/{fileId}/signed-minutes/{minutesId}` | download of those signed minutes, for anyone who may read the file |

## Committees (CBM constitutes; officers read)

| Method | Path | Notes |
|---|---|---|
| GET | `/api/committee-names` | CBM and readers of all committees: `[{id,name,code,version,committees:[{id,status,startsOn,endsOn}]}]` (the committees created from each name, one per period) |
| POST | `/api/committee-names` | CBM `{name}` → name with a code derived from it (session numbers). Unique in the institution ignoring case and spacing: 409 `committee_name.taken` `{name}`; 400 `committee_name.required` |
| PUT | `/api/committee-names/{id}` | CBM `{name,version}` renames the name and every committee created from it; the code is kept |
| DELETE | `/api/committee-names/{id}` | CBM; only while no committee was created from it, 422 `committee_name.in_use` `{name}` → 204 |
| GET | `/api/committees` | `[{id,nameId,name,code,size,status:"ACTIVE"\|"ENDED"\|"DISSOLVED",regulatorAuthRef,regulatorAuthDate,activeMembers,quorumRequired,myRole,currentPeriod:{id,startsOn,endsOn,closedOn,appointmentRef}}]`; an ACTIVE committee whose period starts later is shown as upcoming |
| POST | `/api/committees` | CBM `{nameId,periodStart}` creates a committee from a committee name for one period (end = start + `committee.periodMonths` − 1 day; the start may be in the future). Committees of one name never overlap: the start must be after the previous same-name committee's period end, 422 `committee.period_overlap` `{name,previousEnd,earliestStart}`. Name and code are copied from the name; the size from the previous same-name committee (else the smallest of `committee.allowedSizes`). If the previous one has already ended, its Secretary, open files and pending requests move to the new one at once. 400 `committee.invalid` |
| GET/PUT | `/api/committees/{id}` | PUT: CBM `{size?,regulatorAuthRef?,regulatorAuthDate?,version}` (the name is changed under committee names). GET: detail + `members[]` (`membershipId,userId,fullName,role,termStart,termEnd,consecutiveTerm,status,isProcurementOfficer`) and `periods[]` |
| GET | `/api/committees/{id}/composition` | `{compliant, issues:[{code,severity:"ERROR"\|"WARNING",message,params}], carryOver:{carriedOver,maxCarriedOver,minNew}}`; `carryOver` applies Article 5 (at most `term.consecutiveWarningShare` of the size may continue from the previous term; the Secretary is not counted) |
| GET | `/api/committees/{id}/candidates` | institution users with `eligible` + `ineligibleReason` (`composition.cbm_cannot_be_member`, `composition.project_staff`, `composition.excluded_office`, `composition.already_member`, `composition.seat_limit`) and `otherCommittees[]` (names of other active committees they sit on) |
| POST | `/api/committees/{id}/members/check` | dry-run of an appointment (`{userId,role}`) or of several (`{appointments[]}`) → composition result |
| POST | `/api/committees/{id}/members/batch` | CBM `{termStart, appointments[{userId,role,appointmentRef}]}`: one common start, all or none; composition judged on the whole selection → `{appointed[], warnings[]}` |
| POST | `/api/committees/{id}/members` | CBM `{userId,role,termStart,appointmentRef,renewMembershipId?}`; `appointmentRef` is required (400 `committee.appointment_ref_required`); `termStart` must fall within the open period (422 `committee.term_outside_period` `{from,to}`) and the seat ends with the period (renewal ends the old seat and starts the next consecutive term) → `{membership, warnings[]}`; 422 on `composition.*`, including `composition.seat_limit` `{user,committees,max}` when the person already sits on `committee.maxSeatsPerPerson` (default 1) other active committees |
| POST | `/api/committees/{id}/members/{membershipId}/role` | CBM `{role}`; same seat, term and appointment reference, composition rules apply → `{membership, warnings}` |
| POST | `/api/committees/{id}/members/{membershipId}/end` | `{reason}` |
| POST | `/api/committees/{id}/replacements` | CBM `{scope:"SINGLE"\|"ALL", reason, outgoingMembershipIds[], appointments[{userId,role,termStart,appointmentRef}]}` → `{replacement, appointed[], warnings[]}`; ALL replaces every member except the Secretary for the rest of the current period |
| GET | `/api/committees/{id}/replacements` | history |
| GET | `/api/committees/{id}/delegations` | readers of the committee → `[{id, delegateUserId, delegateName, delegateRole, startsOn, endsOn, reason, grantedByName, grantedAt, revokedAt, state:"ACTIVE"\|"UPCOMING"\|"ENDED"\|"REVOKED"}]` |
| POST | `/api/committees/{id}/delegations` | the seated Chairperson only (403 `committee.chairperson_required`) `{delegateUserId, startsOn, endsOn?, reason?}` (Kigali dates, inclusive; no `endsOn`: until revoked) → delegation. The Chairperson keeps every officer act meanwhile. The delegate is the committee's active Vice-Chairperson or Secretary (422 `delegation.invalid_delegate`); 400 `delegation.invalid`, `delegation.invalid_range`; 422 `delegation.past`; one delegate at a time: 422 `delegation.overlap` `{name, from, to}`, or `delegation.overlap_open` `{name, from}` against an open-ended one. Audit `DELEGATE`; delegate notified `CHAIR_DELEGATED` (or `CHAIR_DELEGATED_OPEN`) |
| POST | `/api/committees/{id}/delegations/{delegationId}/revoke` | the Chairperson → delegation; 409 `delegation.ended`. Audit `REVOKE`; delegate notified `CHAIR_DELEGATION_REVOKED` |
| GET | `/api/me/officer-rights` | `[{committeeId, role, actsAsChair, secretarial, delegation:{startsOn,endsOn}\|null}]` per committee where the user holds an officer seat |

Composition codes: `composition.cbm_cannot_be_member`,
`composition.excluded_office`, `composition.procurement_officer_majority`,
`composition.size_exceeded`, `composition.role_taken`,
`composition.already_member`, `composition.term_limit_reached` (unless `term.limitBlocks` is false),
`composition.consecutive_terms_majority` (when the seat being appointed crosses the limit, unless
`term.consecutiveShareBlocks` is false; otherwise a warning);
warnings `composition.below_size`, `composition.secretary_not_procurement_officer`,
`composition.no_procurement_officer`.

## Files register

| Method | Path | Notes |
|---|---|---|
| GET | `/api/files?committeeId&type&officerId&stage&overdue&procurementType&contractId` | `[{id,fileNumber,itemType,tenderRef,contractId,contractRef,title,procurementType,procurementMethod,procurementOfficerId,officerName,stage,dateReceived,targetDate,overdue,committeeId,committeeCode,bidValidityExpiry,nextSessionNumber,nextSessionAt}]`; `nextSession*` is the earliest planned or ongoing session with the file on its agenda (null when none) |
| POST | `/api/files` | committee officer (Chair, Vice-Chair, Secretary) `{committeeId,itemType,tenderRef?,contractId?,title,procurementType?,procurementMethod?,procurementOfficerId?,dateReceived,targetDate?,referralRef?,referralReason?,bidValidityExpiry?}`; `contractId` required for C, D and G (G: a framework agreement) and refused for other types, 422 `file.contract_required`, `file.contract_not_allowed`, `file.framework_required`. Not type D: an extension comes only from a project staff request, 422 `file.extension_via_request` |
| GET | `/api/files/contract-target?itemType&contractId&dateReceived?` | for an amendment (C) or extension (D) on a contract → `{contractEnd, marginDays, maxTarget, defaultTarget, urgent}` (`{}` otherwise). `maxTarget` = the contract's current completion date less `workflow.contractMarginWorkingDays` (5) working days; when fewer working days are left (`urgent`), `maxTarget` = `defaultTarget` = the completion date. Otherwise `defaultTarget` = the earlier of received + `workflow.targetWorkingDays` and `maxTarget`. File create/update (and request accept) refuse a target beyond `maxTarget`: 422 `file.target_after_contract` `{max, end, margin}`; an empty target takes `defaultTarget`. File list rows and file detail carry `urgent` (open C/D file whose contract ends within the margin); detail also `contractEnd` |
| GET | `/api/files/{id}/documents` | readers of the file → `[{id,fileName,contentType,sizeBytes,uploadedAt,uploadedByName}]` (review documents: ToR, specifications, draft tender documents) |
| POST | `/api/files/{id}/documents` | officer of the file's committee, file open; multipart `file` + `declarationConfirmed=true` (no bid documents, bidder submissions or prices); formats and size as request documents, at most `file.maxDocuments`. 400 `file_document.declaration_required`; 422 `file_document.too_many`, `request.document_type`, `request.document_too_large`, `file.closed` |
| GET · DELETE | `/api/files/{id}/documents/{documentId}` | download (readers) · remove (officer, file open) |
| GET | `/api/files/{id}` | detail + `stageHistory[]`, `targetChanges[{fromDate,toDate,reason,changedAt,changedByName}]`, `reassignments[]`, `decisions[]`, `cbmResponses[]`, `allowedStages[]` |
| PUT | `/api/files/{id}` | edit with `version`; a new `targetDate` is refused (400 `file.target_reason_required`): use `/target` |
| POST | `/api/files/{id}/target` | acting Chair, file open: `{targetDate,reason,version}`; kept in `targetChanges`. 400 `file.target_required`, `file.target_reason_required`, `file.target_unchanged`, `file.invalid_target`; 422 `file.target_after_contract`, `file.closed` |
| POST | `/api/files/{id}/stage` | `{toStage,note}` |
| POST | `/api/files/{id}/reassign` | CBM `{toCommitteeId,reason}` |
| POST | `/api/files/{id}/officer` | CBM `{officerId,financialYear}` |
| POST | `/api/files/{id}/table-requests` | member `{reason}` |
| GET | `/api/committees/{id}/table-requests?status=` | |
| POST | `/api/table-requests/{id}/decide` | Chairperson, Vice-Chairperson or Secretary `{accept,note,sessionId?}` |
| GET | `/api/workflow?type=A` | `{stages[], recommendationCodes[], checklist[]}` from config |

## Contracts

| Method | Path | Notes |
|---|---|---|
| GET/POST | `/api/contracts` | GET: a consultant (REQUESTER without a committee seat or read-all role) gets only their financing agency's contracts (none without an agency); everyone else the whole register. POST: a consultant within their access period only (403 otherwise; the CBM no longer registers contracts) `{contractRef,tenderRef,title,supplierRef,procurementType,currency,originalValue,signedDate,originalCompletionDate,perfSecurityRef,perfSecurityAmount,perfSecurityCurrency,perfSecurityExpiry,isFramework,frameworkExpiry}`. The contract's `financingAgency` is the consultant's own (422 `contract.no_financing_agency` if the CBM has not set it; 400 `contract.invalid_financing_agency` if it is deactivated). Contracts registered before agencies were required have `financingAgency: null` |
| GET/PUT | `/api/contracts/{id}` | GET: another agency's contract is 404 for a consultant. PUT: a consultant of the contract's agency only (403 for others, 404 for another agency's consultant), with `version`; the agency never changes |
| GET | `/api/financing-agencies` | the register `[{id,code,name,active,employeesOnly,version,contractCount}]`, by code. `employeesOnly`: projects run by the institution's employees (seeded: GOVRWANDA, Government of Rwanda), whose people are Procurement Officers or Specialists only |
| POST | `/api/financing-agencies` | CBM `{code,name,employeesOnly?}`: code upper-cased, letters/digits/`-`/`_`, ≤ 20 (400 `financing_agency.invalid_code`, `financing_agency.name_required`; 409 `financing_agency.duplicate`) |
| PUT | `/api/financing-agencies/{id}` | CBM `{name?, active?, employeesOnly?, version}`: mark employees-only (422 `financing_agency.has_consultants` while someone under it holds another position), rename, deactivate (no longer offered for contracts) or reactivate; the code never changes (422 `financing_agency.code_fixed`). Agencies are never deleted |
| GET | `/api/contracts/{id}/timeline` | `{contract, events[{date,kind:"AMENDMENT"\|"EXTENSION",fileId,fileNumber,status,value?,runningCumulative?,runningPct?,newCompletionDate?}], cumulativeApproved, cumulativePct, ceilingPct, currentCompletionDate, perfSecurity:{expiry,state:"VALID"\|"EXPIRING"\|"EXPIRED"\|"NONE"}}` |

## Sessions, attendance, quorum

| Method | Path | Notes |
|---|---|---|
| GET | `/api/sessions?committeeId&from&to` | list with `sessionNumber,kind,scheduledAt,status,agendaCount` |
| POST | `/api/sessions` | officer `{committeeId,kind,scheduledAt,location,shortNoticeReason?, items?:[{fileId,activities}], requests?:[{requestId,contractId?,activities}]}`: schedules the session with its first agenda in one transaction; `requests` are accepted as files of the committee. 422 `session.short_notice_reason_required` `{earliestWithoutShortNotice}`, and agenda, activity and request errors (nothing is kept). One session a day per committee (Kigali date, any kind; cancelled sessions do not count): 422 `session.same_day` `{sessionNumber, date}`. The date must fall within the committee's period (also on reschedule): 422 `session.outside_period` `{from, to}`. Session numbers run per committee name and year, so they continue across periods |
| POST | `/api/sessions/series/preview` | acting Chairperson `{committeeId, weekdays:["MONDAY"…], from, to, time:"HH:mm", location?}` (Kigali dates and time) → `{sessions:[instant], skipped:[date], taken:[date]}`; chosen dates that are not working days (holidays) are skipped, and so are (`taken`) days on which the committee already has a session that is not cancelled; nothing is saved. 403 `committee.acting_chair_required`; 400 `series.weekdays_required`, `series.invalid`, `series.invalid_range`; 422 `series.past`, `series.too_long` `{maxMonths}` (config `session.seriesMaxMonths`), `series.empty` |
| POST | `/api/sessions/series` | same body `+ shortNoticeReason?` → `{sessions[], skipped[], taken[]}`: creates every ORDINARY session of the series, without agenda, all or nothing (errors as preview, and 422 `session.short_notice_reason_required` when the first ones fall inside the notice period) |
| GET | `/api/sessions/activity-options?fileId` | officer of the file's committee `{allowed, outstanding}` (before a session exists) |
| GET | `/api/sessions/{id}` | `{session, committee, agenda[] (each with activities[{id,activityCode,status,note,recordedAt,recordedByName,carriedFromId,carriedFromSession}]), members[], quorum, myRole, myApology, signedMinutes[{id,fileName,sizeBytes,uploadedAt,uploadedByName,sentAt,fileId,fileNumber,requestNumber}]}` (`signedMinutes`: the signed minutes attached for this session's decisions on requests; download with `GET /api/files/{fileId}/signed-minutes/{id}`) |
| PUT | `/api/sessions/{id}` | officer, with `version`; a new date is refused like a creation on an occupied day (422 `session.same_day`) |
| GET | `/api/sessions/{id}/quorum` | live quorum |
| POST | `/api/sessions/{id}/status` | `{status:"IN_PROGRESS"\|"HELD"\|"CANCELLED", reason?}`; opening (IN_PROGRESS, or HELD straight from PLANNED) before the scheduled time needs `reason` (400 `session.early_open_reason_required`), kept as `earlyOpenReason` on the session and in the audit, and only on the session's own day in Kigali (422 `session.early_open_other_day` `{date}`); HELD 422 `session.activities_unrecorded` while an activity is still PLANNED; CANCELLED only without an agenda (422 `session.agenda_to_move`: use `/cancel`). A PLANNED session opens by itself at its scheduled time (per-minute job: IN_PROGRESS, members presumed present, audit `SESSION_OPENED_AT_START`). When a session opens (by itself or by an officer), the committee's earlier session still IN_PROGRESS ends (HELD, audit `SESSION_ENDED_BY_NEXT`): open votes are closed and counted, items with nothing recorded and no vote move to the new session (members notified `AGENDA_ITEM_MOVED`), and activities left PLANNED become NOT_COMPLETED (offered for carry-over) |
| POST | `/api/sessions/{id}/cancel` | officer, PLANNED session `{reason?, agenda?:"NEXT"\|"SESSION"\|"NEW_SESSION", targetSessionId?, newSession?:{scheduledAt,kind?,location?,shortNoticeReason?}}` → `{session, movedTo:{id,sessionNumber}\|null, moved}`. With an agenda the destination is required (400 `session.agenda_destination_required`): NEXT = the committee's next planned or open session (422 `session.no_next_session`), SESSION = a planned or open session of the committee (422 `session.invalid_target`), NEW_SESSION = scheduled in the same transaction after the cancellation (session creation rules and errors apply). Items move with their activities and draft decision to the end of the target's agenda; a file already there keeps that item and gains missing activities; an item with declarations of interest stays on the cancelled session, status DEFERRED (declarations are never altered), and the file gets a new item. Members are notified (`SESSION_CANCELLED`, `SESSION_CANCELLED_MOVED`) |
| POST | `/api/sessions/{id}/postpone` | officer `{reason, agenda, targetSessionId?, newSession?}` → as `/cancel`. Postpones the whole session: PLANNED, or IN_PROGRESS while no activity is recorded and no decision is past DRAFT (422 `session.postpone_started`); `reason` required (400 `session.postpone_reason_required`); an agenda is required (422 `session.nothing_to_postpone`). Status becomes CANCELLED (audit `postponed:true`); members notified `SESSION_POSTPONED` |
| POST | `/api/sessions/{id}/agenda/move` | officer `{itemIds, agenda, targetSessionId?, newSession?, reason?}` → `{movedTo, moved, agendaItemId}`. Postpones several items together to one session (400 `agenda.items_required`); per-item rules as below; audit `AGENDA_POSTPONED` when a reason is given |
| POST | `/api/sessions/{id}/agenda/{itemId}/move` | officer, PLANNED or IN_PROGRESS session `{agenda:"NEXT"\|"SESSION"\|"NEW_SESSION", targetSessionId?, newSession?}` → `{movedTo:{id,sessionNumber}, agendaItemId}`. Same destinations, errors and moving rules as `/cancel`, for one item; the source session goes on. 422 `agenda.move_recorded` once an activity of the item is recorded (carry it over instead), 422 `agenda.move_decision` once its decision is past DRAFT; a DEFERRED item is not found. Audit `AGENDA_MOVED`; members notified `AGENDA_ITEM_MOVED` |
| POST | `/api/sessions/{id}/agenda` | officer `{fileId?, itemType, adminKind?, adminNote?, activities?:[code]}`; codes from `agenda.activities[itemType]` (type A: the evaluation stage codes); omitted → the file's outstanding activities. 422 `agenda.out_of_scope`, `agenda.type_mismatch`, `agenda.file_other_committee`, `agenda.activity_required`, `agenda.activity_unknown`, `agenda.activity_done` |
| GET | `/api/sessions/{id}/activity-options?fileId` | officer `{allowed:[code], outstanding:[code]}` |
| POST | `/api/sessions/{id}/activities/{activityId}` | officer, session IN_PROGRESS `{status:"COMPLETED"\|"NOT_COMPLETED", note?}` (note required when not completed). Type A stage codes complete the evaluation stage (its checks apply) and are completed by it; When voting adopts the recommendation, RECOMMENDATION/A6 and, outside type A, every other planned activity of the item (the review) complete; when it is not adopted, RECOMMENDATION/A6 becomes NOT_COMPLETED with the vote as its note, and once its session is HELD it is carried over automatically to the committee's next PLANNED/IN_PROGRESS session, or to the next session created (audit `CARRY_OVER_NOT_ADOPTED`). 422 `activity.session_not_in_progress`, `activity.stage_completed`, `activity.recommendation_not_adopted`; 400 `activity.reason_required` |
| PUT | `/api/sessions/{id}/activities/{activityId}/minutes` | officer, session IN_PROGRESS or HELD `{text, version?}` → activity with `minutesText`; included under its item in the session minutes (regenerate them). 422 `activity.minutes_not_open`, `activity.minutes_final` |
| GET | `/api/sessions/{id}/carry-over` | activities NOT_COMPLETED in earlier HELD sessions of the committee, not yet carried over: `[{id,activityCode,note,fileId,fileNumber,title,itemType,sessionNumber,scheduledAt}]` |
| POST | `/api/sessions/{id}/carry-over` | officer `{activityIds}` → activities planned on this agenda (item created if needed) with `carriedFromId`; each activity is carried once. 422 `agenda.carry_over_invalid` |
| DELETE | `/api/sessions/{id}/agenda/{itemId}` | removes its planned activities; 422 `agenda.has_activity_record` once one is recorded |
| PUT | `/api/sessions/{id}/agenda/order` | `[itemId…]` |
| PUT | `/api/sessions/{id}/attendance/{membershipId}` | officer records an absence `{status: ABSENT_WITH_PERMISSION\|ON_LEAVE\|ABSENT_UNJUSTIFIED, clientRecordedAt, baseVersion?}` → `{attendance, quorum}`; 422 `attendance.present_by_check_in` for `PRESENT`; 409 `attendance.conflict` `{server}` |
| POST | `/api/sessions/{id}/check-in` | self, active member of the committee, session IN_PROGRESS `{clientRecordedAt, baseVersion?}` → `{attendance (PRESENT), quorum}`; 422 `attendance.check_in_not_open`; 403 `committee.member_required`; 409 `attendance.conflict` `{server}` (may be queued offline) |
| POST | `/api/sessions/{id}/apologies` | self `{kind,reason,clientRecordedAt}` → apology (`timely`) |

`quorum = {committeeSize, required, present, met, exactlyAtQuorum, needed, rule:"3/5"}`

## Decisions, votes, conflict of interest, CBM

| Method | Path | Notes |
|---|---|---|
| GET | `/api/agenda-items/{id}/declarations` | `{view, declarations[], presumedNone[], summary{declared, withInterest, noInterest}}`; present members who declared nothing are in `presumedNone` (no interest by default) and counted in `noInterest`; `view` FULL for the committee's officers, MEMBER for other members (`details` only on their own), SUMMARY for the CBM and other readers (counts only, lists empty) |
| POST | `/api/agenda-items/{id}/declarations` | **step-up**; self `{hasInterest, interestKind?, details?}`; only needed to declare an interest (excludes the member from the vote) |
| GET | `/api/declarations/export?sessionId=` | officer; CSV |
| GET | `/api/agenda-items/{id}/decision` | `{view, decision?, votes[], threshold:{present,excluded,eligible,required,rule}, myVote, canVote}`; `view` FULL for the committee's officers (every vote and dissent reason), SUMMARY for other members, the CBM and other readers (`votes` empty, the tally stays on `decision`, members get their own vote as `myVote`) |
| POST | `/api/agenda-items/{id}/decision` | officer draft `{recommendationCode,recommendationText,recommendedBidderRef?,contractValue?,currency?,structuredOutcome?}`. D: the committee accepts (`GRANT_EXTENSION`) or rejects (`REFUSE_EXTENSION`); accepting sets `structuredOutcome.approvedCompletionDate`, by default the requested date, after the current completion date and never later than the requested date (400 `decision.extension_date_required` if unreadable, 422 `decision.extension_date_range`); no extension request recorded 422 `decision.extension_not_recorded`. A rejection carries no date |
| GET | `/api/decisions/{id}` | decision record (with stored `configSnapshot`) |
| PUT | `/api/decisions/{id}` | draft edit with `version` |
| POST | `/api/decisions/{id}/open-voting` | officer; 422 `decision.no_quorum` (declarations are not awaited: no interest is the default) |
| POST | `/api/decisions/{id}/votes` | **step-up**; `{choice:"FOR"\|"AGAINST"\|"ABSTAIN", dissentReason?}` (reason required unless FOR) |
| POST | `/api/decisions/{id}/close-voting` | officer, fallback only → `ADOPTED`/`NOT_ADOPTED`. A vote runs for `voting.periodMinutes` (decision `votingClosesAt`) and closes by itself at the end (job every 15 s) or once every eligible member has voted; before that 422 `vote.period_running` `{closesAt}`. Votes after the end: 422 `vote.period_over`. Members who did not vote are not counted in favour and are listed in the minutes (`notVoted`). Closing a session with a vote open: 422 `session.voting_open` |
| POST | `/api/decisions/{id}/issue` | Chairperson, Vice-Chairperson or Secretary, **step-up** → `ISSUED` |
| POST | `/api/decisions/{id}/submit-to-cbm` | officer → file stage `SUBMITTED_TO_CBM`. A file from a request: 422 `decision.answer_requester` (answered to the requester, see `POST /api/requests/{id}/messages`) |
| GET | `/api/cbm/pending` | CBM: issued recommendations awaiting response (files from a request excluded) |
| POST | `/api/decisions/{id}/cbm-response` | CBM `{response:"APPROVED"\|"RETURNED_FOR_CORRECTION"\|"OTHER", reasons}`; a file from a request: 422 `decision.answer_requester` |

## Type A evaluation, checklists

| Method | Path | Notes |
|---|---|---|
| GET | `/api/files/{id}/evaluation` | `{evaluation, criteriaLocked, stages[{code,sequence,status,outcome,data,completedByName,completedAt,blockers[]}], bidderResults[], abnormalPriceChecks[], cureRequests[], dueDiligence[], clarifications[], bidValidity}` |
| POST | `/api/files/{id}/evaluation/criteria-lock` | `{confirmed:true, defectFindings?}` |
| PUT | `/api/files/{id}/evaluation/findings` | `{defectFindings}` |
| POST | `/api/files/{id}/evaluation/stages/{code}/start` · `/complete` | complete `{outcome}`; 422 lists blockers |
| PUT | `/api/files/{id}/evaluation/stages/{code}` | `{data, outcome, version}` |
| PUT | `/api/files/{id}/evaluation/stages/{code}/bidders` | `{bidderRef,result,failedRequirement?,failureReason?,rank?}`. At **A2** result and rank are ignored: bidders are recorded in ranked order once `evaluatedCount`/`passingCount` are saved; the first `passingCount` pass with ranks 1, 2, …, the rest (up to `evaluatedCount`) fail and need requirement and reason; re-recording a bidder keeps its place. 422 `evaluation.counts_first`, `evaluation.all_bidders_recorded` |
| DELETE | `/api/files/{id}/evaluation/stages/{code}/bidders/{bidderRef}` | officer, stage in progress: removes the bidder's result; ranks after it move up |
| POST/PUT | `/api/files/{id}/abnormal-prices` · `/api/abnormal-prices/{id}` | 422 `evaluation.abnormal_rejection_without_exchange` |
| POST/PUT | `/api/files/{id}/cure-requests` · `/api/cure-requests/{id}` | deadline = issuedOn + N working days |
| POST/PUT | `/api/files/{id}/due-diligence` · `/api/due-diligence/{id}` | |
| POST/PUT | `/api/files/{id}/clarifications` · `/api/clarifications/{id}` | |
| POST | `/api/files/{id}/evaluation/raise-rejection-of-all` | `{ground,reason}` → new type F file |
| GET | `/api/files/{id}/checklist` / PUT `/api/files/{id}/checklist/{itemCode}` | `{answer:"YES"\|"NO"\|"NOT_APPLICABLE", note, version?}` (note required unless YES); answered only while the file is on the agenda of a session in progress (422 `checklist.not_in_session` `{session?}`) → `{agenda{sessionId,sessionNumber,sessionStatus,scheduledAt,agendaItemId}|null, editable, itemType, items[{code,labelKey,answer,note,answeredAt,version}], summary{total,answered,yes,no,notApplicable,complete,findings,suggestedOutcome}}` |

`bidValidity = {expiry, regulatorRequestDeadline, daysToRequestDeadline, daysToExpiry, state:"OK"\|"REQUEST_DUE_SOON"\|"REQUEST_OVERDUE"\|"EXPIRING"\|"EXPIRED"\|"NOT_SET"}`

## Type C / D

| Method | Path | Notes |
|---|---|---|
| GET/POST/PUT | `/api/files/{id}/amendment` | request + `assessment` |
| GET/POST/PUT | `/api/files/{id}/extension` | request + `assessment` + `fromRequest` (request number when the extension came from a project staff request: then PUT may not change `groundCode` or `groundDetails`, 422 `extension.from_request`). `requestedCompletionDate` and `requestReceivedOn` are fixed once recorded on any file (422 `extension.dates_fixed`); the date received cannot be after today (400 `extension.received_in_future`). An approved extension moves the contract's completion date to the decision's `approvedCompletionDate`; it takes effect on the CBM's approval or, for a file from a request, when the outcome is sent to the requester (`NOT_APPROVED` rejects it). The same applies to amendments |
| POST | `/api/files/{id}/extension/cost-claim` | `{requestedValue, description?}` → `{fileId, fileNumber}` of the linked type C file |
| POST | `/api/files/{id}/amendment/freeze` | officer: freeze assessment + config snapshot (also automatic once the file's recommendation is ISSUED) |

`assessment` (C) = `{currency, originalValue, priorApprovedCumulative,
pendingOtherAmendments, requestedValue, resultingCumulative, resultingPct,
ceilingPct, warningPct, absoluteCeiling, level:"OK"\|"APPROACHING"\|"EXCEEDED",
qualitative:{answered, affectsSubstance, justification, passes},
quantitative:{withinPct, withinAbsolute, passes},
route:"ENTITY"\|"ESCALATED", escalation:{leadDays, submitBy, daysRemaining,
sufficient}, warnings[]}`

`assessment` (D) = `{receivedBeforeCompletion, ground, bidderFault,
penaltiesPrompt, reasoningRequired, costClaim, linkedAmendmentFileId,
forceMajeure:{days, autoCancelDays, exceeded}, extensionDays}`

Additions (B2): amendment GET returns `{fileId, fileNumber, contract, request, assessment,
frozen, frozenAt?, otherAmendments[]}`; assessment also carries `priorApprovedPct,
includingPendingPct, barred, admissible, preview, prompts{perfSecurityReviewRequired,
perfSecurityExtend, perfSecurityIncrease, deliverablesChange, keyPersonnelApplies,
keyPersonnelChange, replacementEqualOrBetter}`; `warnings[]` are `{code, params}`.
Extension assessment also carries `warnings[], blockers[], readyForRecommendation`
(bidder-fault ground requires `penaltiesConsidered=true` and `bidderFaultReasoning`).
Money fields are decimal strings. Status follows the decision log on read: ISSUED →
RECOMMENDED (assessment frozen); CBM APPROVED of APPROVE_AMENDMENT / GRANT_* →
APPROVED (extension moves `contract.currentCompletionDate`, using
`structuredOutcome.approvedCompletionDate` if present); of REJECT_AMENDMENT /
REFUSE_EXTENSION / APPLY_DELAY_PENALTIES → REJECTED. Timeline events also carry
`projectedCumulative/projectedPct` for pending amendments; result adds `currency,
warningPct, level, headroom, originalCompletionDate`, `perfSecurity.coversCompletion`.

Evaluation view (B2): stages carry `nameKey, nextAction:"START"\|"COMPLETE"\|"NONE",
blockers[{code:"evaluation.blocker.*", params}]`; payload adds `currentStage, complete,
config{preliminaryRequirements, cureItems, cureWorkingDays, bidSecurityDeclarationThreshold,
allBidsGrounds}, issuedDecision`. Start/complete failures are 422 `evaluation.stage_blocked`
with `params.blockers`. Cure requests add `workingDaysRemaining, overdue, suppliedLate`.
Stage data keys containing score/price/amount/cost/points are refused (422
`evaluation.scores_not_stored`).

## Minutes

| Method | Path | Notes |
|---|---|---|
| POST | `/api/sessions/{id}/minutes/generate` | (re)generate draft content |
| GET | `/api/sessions/{id}/minutes` | `{minutes, acknowledgements[], pendingAcknowledgements[]}` |
| PUT | `/api/minutes/{id}` | `{secretaryNotes, version}` |
| POST | `/api/minutes/{id}/submit-for-review` · `/acknowledge` · `/finalise` | |
| GET | `/api/minutes/{id}/docx` | download (server-side Apache POI on the institution template) |

## Notifications, dashboards, reports

| Method | Path | Notes |
|---|---|---|
| GET | `/api/notifications?unread=true` | `[{id,kind,title,body,link,createdAt,readAt}]` |
| POST | `/api/notifications/{id}/read` | |
| GET | `/api/push/vapid-public-key` | |
| POST/DELETE | `/api/push/subscriptions` | `{endpoint, keys:{p256dh, auth}}` |
| GET | `/api/dashboard/member` | my files, sessions, pending declarations, attendance |
| GET | `/api/dashboard/chair?committeeId=` | workload, overdue by stage/type, quorum risk, turnaround, validity expiring, ceilings |
| GET | `/api/dashboard/cbm?committeeId` | optional `committeeId` narrows every section to that committee; `committeeOptions` always lists every active committee (for the selector); committees, pending recommendations, compliance, term expiries, workload, requests (`requestCounts`, `requestsByType`, `requestsAwaiting`; drafts excluded) |
| GET | `/api/reports/summary?from&to&committeeId` (+ `.csv`) | files by type, sessions held, attendance |

## Notification landing routes (frontend)

Each reminder links to one screen that answers one question with one action:
`/n/bid-validity/:fileId`, `/n/cure/:cureRequestId`, `/n/term/:membershipId`,
`/n/session/:sessionId`, `/n/declaration/:agendaItemId`,
`/n/vote/:decisionId`, `/n/minutes/:minutesId`,
`/n/contract/:contractId`, `/n/recommendation/:decisionId`.
