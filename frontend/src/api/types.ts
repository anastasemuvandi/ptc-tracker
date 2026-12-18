/**
 * Types mirroring docs/API.md. UUID-typed fields are opaque strings: never
 * parse, slice, sort by or display them.
 */
export type Uuid = string;
export type IsoDate = string; // YYYY-MM-DD (Africa/Kigali calendar date)
export type IsoInstant = string; // ISO-8601 UTC
export type Decimal = string | number;

export type InstitutionRole = 'PLATFORM_ADMIN' | 'INSTITUTION_ADMIN' | 'CBM' | 'READ_ONLY' | 'REQUESTER';
export type RequesterCategory = 'SHORT_TERM' | 'LONG_TERM';
/** Position of a consultant (or acting PM) registered by the CBM to send requests. */
export type RequesterPosition = 'PROJECT_MANAGER' | 'PROCUREMENT_SPECIALIST' | 'PROCUREMENT_OFFICER' | 'ACTING_PM';
/** A consultant's access period (from a start date; short term also ends on a date) and position. */
export interface RequesterAccessInput {
  category: RequesterCategory; accessFrom?: IsoDate; accessUntil?: IsoDate; position?: RequesterPosition;
  /** The consultant's financing agency (code in the CBM's register). */
  financingAgency?: string;
}
export type CommitteeRole = 'CHAIRPERSON' | 'VICE_CHAIRPERSON' | 'SECRETARY' | 'MEMBER';
export type ItemType = 'A' | 'B' | 'C' | 'D' | 'E' | 'F' | 'G' | 'H' | 'I';
export type ProcurementType = 'WORKS' | 'GOODS' | 'CONSULTANCY' | 'NON_CONSULTANCY';
export type Locale = 'en' | 'fr' | 'rw';

// ------------------------------------------------------------------ auth
export type LoginStatus = 'OK' | 'MFA_REQUIRED' | 'MFA_ENROLMENT_REQUIRED';
export interface LoginResponse {
  status: LoginStatus;
  accessToken?: string;
  expiresIn?: number;
  challenge?: string;
}
export interface TokenResponse {
  status: 'OK';
  accessToken: string;
  expiresIn: number;
}
export interface Enrolment {
  secret: string;
  otpauthUri: string;
}
export interface EnrolmentConfirmed {
  recoveryCodes: string[];
  accessToken?: string;
  expiresIn?: number;
}
export interface MfaStatus {
  enrolled: boolean;
  required: boolean;
  recoveryCodesRemaining: number;
}

// ------------------------------------------------------------- identity
export interface MyCommittee {
  committeeId: Uuid;
  name: string;
  code: string;
  role: CommitteeRole;
  membershipId: Uuid;
  termEnd: IsoDate;
}
/** What an officer may do today on a committee: officer acts (as Chairperson) and secretarial work. */
export interface OfficerRights {
  committeeId: Uuid;
  role: CommitteeRole;
  actsAsChair: boolean;
  secretarial: boolean;
  /** Set when the user acts as Chairperson today through a delegation. */
  /** endsOn null: until the Chairperson takes it back. */
  delegation: { startsOn: IsoDate; endsOn: IsoDate | null } | null;
}
/** The Chairperson's officer work handed to the Vice-Chairperson or the Secretary for a period. */
export interface ChairDelegation {
  id: Uuid;
  delegateUserId: Uuid;
  delegateName: string;
  delegateRole: 'VICE_CHAIRPERSON' | 'SECRETARY';
  startsOn: IsoDate;
  /** null: until the Chairperson takes it back. */
  endsOn: IsoDate | null;
  reason: string | null;
  grantedByName: string;
  grantedAt: IsoInstant;
  revokedAt: IsoInstant | null;
  state: 'ACTIVE' | 'UPCOMING' | 'ENDED' | 'REVOKED';
}
export interface Me {
  id: Uuid;
  email: string;
  fullName: string;
  locale: Locale;
  institutionId: Uuid | null;
  roles: InstitutionRole[];
  mfaVerified: boolean;
  isProcurementOfficer: boolean;
  /** A consultant's financing agency: the contracts they register and request on. */
  financingAgency?: string | null;
  committees: MyCommittee[];
  institution?: { name: string; abbreviation: string; defaultCurrency?: string };
}
export interface UserRow {
  id: Uuid;
  email: string;
  fullName: string;
  jobTitle: string | null;
  officeHolderCode: string | null;
  isProcurementOfficer: boolean;
  status: 'INVITED' | 'ACTIVE' | 'LOCKED' | 'DISABLED';
  locale: Locale;
  roles: InstitutionRole[];
  requesterCategory: RequesterCategory | null;
  accessFrom: IsoDate | null;
  accessUntil: IsoDate | null;
  requesterPosition: RequesterPosition | null;
  financingAgency: string | null;
}
export interface Institution {
  id: Uuid;
  name: string;
  abbreviation: string;
  institutionType: string;
  supervisingAuthority: string | null;
  minutesLetterhead: string | null;
  minutesFontFamily: string;
  minutesFontSize: number;
  holidayOverride: boolean;
  defaultCurrency: string;
  status: string;
  hasMinutesTemplate: boolean;
  version: number;
}
export interface ConfigSnapshot {
  resolvedAt: IsoInstant;
  values: Record<string, unknown>;
  sources: Record<string, { scope: 'PLATFORM' | 'INSTITUTION'; effectiveFrom: IsoInstant; ruleId: Uuid }>;
}
export interface ConfigHistoryRow {
  id: Uuid;
  ruleKey: string;
  ruleValue: string;
  effectiveFrom: IsoInstant;
  reason: string | null;
  legalReference: string | null;
  createdAt: IsoInstant;
  createdByName: string | null;
  scope: 'PLATFORM' | 'INSTITUTION';
}
export interface Holiday {
  id: Uuid;
  holidayDate: IsoDate;
  name: string;
  kind: 'ADD' | 'REMOVE';
  scope: 'PLATFORM' | 'INSTITUTION';
}
export interface AuditRow {
  id: Uuid;
  occurredAt: IsoInstant;
  actorId: Uuid | null;
  actorName: string | null;
  action: string;
  entityType: string;
  entityId: Uuid | null;
  previousValue: string | null;
  newValue: string | null;
  ipAddress: string | null;
}
export interface PlatformMetric {
  institutionId: Uuid;
  name: string;
  abbreviation: string;
  status: string;
  committees: number;
  activeUsers: number;
  openFiles: number;
  overdueFiles: number;
  sessionsLast30Days: number;
  lastActivity: IsoInstant | null;
}

export interface InstitutionAdmin {
  id: Uuid;
  fullName: string;
  email: string;
  status: UserRow['status'];
  mfaEnrolled: boolean;
}

// ------------------------------------------------------------ committees
export interface CommitteePeriod {
  id: Uuid;
  startsOn: IsoDate;
  endsOn: IsoDate;
  closedOn: IsoDate | null;
  appointmentRef: string | null;
}
export interface CommitteeSummary {
  id: Uuid;
  /** The committee name (Settings) it was created from; committees of one name are told apart by period. */
  nameId: Uuid;
  name: string;
  code: string;
  size: number;
  status: 'ACTIVE' | 'ENDED' | 'DISSOLVED';
  regulatorAuthRef: string | null;
  regulatorAuthDate: IsoDate | null;
  activeMembers: number;
  quorumRequired: number;
  myRole: CommitteeRole | null;
  currentPeriod: CommitteePeriod | null;
  version?: number;
}
/** A committee name kept by the CBM in Settings, with its committees (one per period). */
export interface CommitteeName {
  id: Uuid;
  name: string;
  code: string;
  version: number;
  committees: { id: Uuid; status: CommitteeSummary['status']; startsOn: IsoDate | null; endsOn: IsoDate | null }[];
}
export interface CommitteeMember {
  membershipId: Uuid;
  userId: Uuid;
  fullName: string;
  role: CommitteeRole;
  termStart: IsoDate;
  termEnd: IsoDate;
  consecutiveTerm: number;
  status: 'ACTIVE' | 'ENDED' | 'REPLACED';
  isProcurementOfficer: boolean;
}
export interface CommitteeDetail extends CommitteeSummary {
  members: CommitteeMember[];
  periods: CommitteePeriod[];
}
export interface RuleIssue {
  code: string;
  severity: 'ERROR' | 'WARNING';
  message: string;
  params: Record<string, unknown>;
}
export interface CompositionResult {
  compliant: boolean;
  issues: RuleIssue[];
  /** Article 5 carry-over; the Secretary is not counted. */
  carryOver: { carriedOver: number; maxCarriedOver: number; minNew: number };
}
export interface Candidate {
  userId: Uuid;
  fullName: string;
  jobTitle?: string | null;
  isProcurementOfficer: boolean;
  officeHolderCode?: string | null;
  /** Names of the other active committees the person sits on. */
  otherCommittees: string[];
  eligible: boolean;
  ineligibleReason: string | null;
}
export interface Appointment {
  userId: Uuid;
  role: CommitteeRole;
  termStart: IsoDate;
  appointmentRef?: string;
}
export interface Replacement {
  id: Uuid;
  scope: 'SINGLE' | 'ALL';
  reason: string;
  performedAt: IsoInstant;
}

// ----------------------------------------------------------------- files
export interface FileRow {
  id: Uuid;
  fileNumber: string;
  itemType: ItemType;
  tenderRef: string | null;
  contractId: Uuid | null;
  contractRef: string | null;
  title: string;
  procurementType: ProcurementType | null;
  procurementMethod: string | null;
  procurementOfficerId: Uuid | null;
  officerName: string | null;
  stage: string;
  dateReceived: IsoDate;
  targetDate: IsoDate | null;
  overdue: boolean;
  /** An open amendment or extension whose contract ends within the configured margin. */
  urgent?: boolean;
  committeeId: Uuid;
  committeeCode: string;
  committeeName: string;
  bidValidityExpiry: IsoDate | null;
  /** The earliest planned or ongoing session with the file on its agenda (list only). */
  nextSessionNumber?: string | null;
  nextSessionAt?: IsoInstant | null;
}
export interface StageHistoryRow {
  fromStage: string | null;
  toStage: string;
  note: string | null;
  changedAt: IsoInstant;
  changedByName?: string | null;
}
/** Target-date limits of an amendment or extension on a contract. */
export interface ContractTarget {
  contractEnd: IsoDate;
  marginDays: number;
  maxTarget: IsoDate;
  defaultTarget: IsoDate;
  urgent: boolean;
}
export interface FileDetail extends FileRow {
  /** The contract's completion date, for an open amendment or extension. */
  contractEnd?: IsoDate | null;
  referralRef: string | null;
  referralReason: string | null;
  version: number;
  stageHistory: StageHistoryRow[];
  /** Changes of the target date after registration, oldest first. */
  targetChanges?: { fromDate: IsoDate | null; toDate: IsoDate; reason: string; changedAt: IsoInstant; changedByName?: string | null }[];
  reassignments: { fromCommitteeName?: string; toCommitteeName?: string; reason: string; performedAt: IsoInstant }[];
  decisions: DecisionSummary[];
  cbmResponses: CbmResponse[];
  allowedStages: string[];
}
export interface NewFile {
  committeeId: Uuid;
  itemType: ItemType;
  tenderRef?: string;
  contractId?: Uuid;
  title: string;
  procurementType?: ProcurementType;
  procurementMethod?: string;
  procurementOfficerId?: Uuid;
  dateReceived: IsoDate;
  targetDate?: IsoDate;
  referralRef?: string;
  referralReason?: string;
  bidValidityExpiry?: IsoDate;
}
export interface TableRequest {
  id: Uuid;
  fileId: Uuid;
  fileNumber?: string;
  title?: string;
  requestedByName?: string;
  requestedAt: IsoInstant;
  reason: string | null;
  status: 'PENDING' | 'ACCEPTED' | 'DECLINED';
}
export interface Workflow {
  stages: string[];
  recommendationCodes: string[];
  checklist: string[];
}

// ------------------------------------------------------------- contracts
export interface Contract {
  id: Uuid;
  contractRef: string;
  tenderRef: string | null;
  title: string;
  supplierRef: string | null;
  procurementType: ProcurementType;
  /** Code of an agency of the CBM's register (e.g. AFD); null for contracts registered before it was required. */
  financingAgency: string | null;
  currency: string;
  originalValue: Decimal;
  signedDate: IsoDate | null;
  originalCompletionDate: IsoDate;
  currentCompletionDate: IsoDate;
  perfSecurityRef: string | null;
  perfSecurityAmount: Decimal | null;
  perfSecurityCurrency: string | null;
  perfSecurityExpiry: IsoDate | null;
  isFramework: boolean;
  frameworkExpiry: IsoDate | null;
  status: string;
  version?: number;
}
/** An agency financing contracts, from the CBM's register. */
export interface FinancingAgency {
  id: Uuid;
  code: string;
  name: string;
  /** Inactive agencies stay on their contracts but cannot be chosen for new ones. */
  active: boolean;
  /** Projects run by employees (e.g. Government of Rwanda): Procurement Officers and Specialists only, no consultants. */
  employeesOnly: boolean;
  version: number;
  contractCount: number;
}
export interface TimelineEvent {
  date: IsoDate;
  kind: 'AMENDMENT' | 'EXTENSION';
  fileId: Uuid;
  fileNumber: string;
  status: string;
  value?: Decimal | null;
  runningCumulative?: Decimal | null;
  runningPct?: Decimal | null;
  projectedCumulative?: Decimal | null;
  projectedPct?: Decimal | null;
  newCompletionDate?: IsoDate | null;
  previousCompletionDate?: IsoDate | null;
  groundCode?: string | null;
  description?: string | null;
}
export interface ContractTimeline {
  contract: Contract;
  events: TimelineEvent[];
  currency: string;
  cumulativeApproved: Decimal;
  cumulativePct: Decimal;
  ceilingPct: Decimal;
  warningPct?: Decimal;
  level?: 'OK' | 'APPROACHING' | 'EXCEEDED';
  headroom?: Decimal;
  originalCompletionDate?: IsoDate;
  currentCompletionDate: IsoDate;
  perfSecurity: { expiry: IsoDate | null; state: 'VALID' | 'EXPIRING' | 'EXPIRED' | 'NONE'; coversCompletion?: boolean; ref?: string | null; amount?: Decimal | null; currency?: string | null };
}

// -------------------------------------------------------------- sessions
export type AttendanceStatus = 'PRESENT' | 'ABSENT_WITH_PERMISSION' | 'ON_LEAVE' | 'ABSENT_UNJUSTIFIED';
export interface Quorum {
  committeeSize: number;
  required: number;
  present: number;
  met: boolean;
  exactlyAtQuorum: boolean;
  needed: number;
  rule: string;
}
export interface SessionRow {
  id: Uuid;
  committeeId: Uuid;
  committeeCode?: string;
  committeeName?: string;
  sessionNumber: string;
  kind: 'ORDINARY' | 'EXTRAORDINARY';
  scheduledAt: IsoInstant;
  location: string | null;
  status: 'PLANNED' | 'IN_PROGRESS' | 'HELD' | 'CANCELLED';
  agendaCount?: number;
  shortNotice?: boolean;
  shortNoticeReason?: string | null;
  /** Why an officer opened the session before its scheduled time. */
  earlyOpenReason?: string | null;
  version?: number;
}
/** A series of ordinary sessions: the chosen weekdays at one Kigali time, from one date to another. */
export interface SeriesBody {
  committeeId: Uuid;
  weekdays: string[];
  from: string;
  to: string;
  time: string;
  location?: string;
  shortNoticeReason?: string;
}
export interface SeriesPlan {
  sessions: IsoInstant[];
  /** Chosen dates that are not working days (holidays). */
  skipped: string[];
  /** Chosen dates on which the committee already has a session (one session a day). */
  taken: string[];
}
export interface SeriesResult {
  sessions: SessionRow[];
  skipped: string[];
  taken: string[];
}
export interface AgendaItem {
  id: Uuid;
  position: number;
  itemType: ItemType;
  fileId: Uuid | null;
  fileNumber: string | null;
  title: string | null;
  adminKind: 'ADOPT_MINUTES' | 'WORK_PLANNING' | 'MEMBER_INDUCTION' | null;
  adminNote: string | null;
  status: 'PENDING' | 'DISCUSSED' | 'DEFERRED';
  decisionId?: Uuid | null;
  decisionStatus?: string | null;
  activities: AgendaActivity[];
}
export type ActivityStatus = 'PLANNED' | 'COMPLETED' | 'NOT_COMPLETED';
export interface AgendaActivity {
  id: Uuid;
  agendaItemId: Uuid;
  activityCode: string;
  status: ActivityStatus;
  note: string | null;
  /** Minutes of this activity, included under its item in the session minutes. */
  minutesText?: string | null;
  version?: number;
  recordedAt: IsoInstant | null;
  recordedByName: string | null;
  carriedFromId: Uuid | null;
  carriedFromSession: string | null;
}
export interface CarryOverCandidate {
  id: Uuid;
  activityCode: string;
  note: string;
  fileId: Uuid;
  fileNumber: string;
  title: string;
  itemType: ItemType;
  sessionNumber: string;
  scheduledAt: IsoInstant;
}
export interface Apology {
  kind: 'ABSENT_WITH_PERMISSION' | 'ON_LEAVE';
  reason: string;
  submittedAt: IsoInstant;
  timely: boolean;
}
export interface SessionMember {
  membershipId: Uuid;
  userId: Uuid;
  fullName: string;
  role: CommitteeRole;
  attendance: { status: AttendanceStatus; version: number; recordedAt?: IsoInstant } | null;
  apology: Apology | null;
  unnotifiedAbsence?: boolean;
}
export interface SessionDetail {
  session: SessionRow;
  committee: { id: Uuid; name: string; code: string; size: number };
  agenda: AgendaItem[];
  members: SessionMember[];
  quorum: Quorum;
  myRole: CommitteeRole | null;
  myApology: Apology | null;
  /** Signed minutes attached for this session's decisions on requests (sentAt null until sent). */
  signedMinutes: (SignedMinutesRow & { sentAt: IsoInstant | null; fileId: Uuid; fileNumber: string | null; requestNumber: string })[];
}

// ------------------------------------------------- decisions, votes, COI
export type VoteChoice = 'FOR' | 'AGAINST' | 'ABSTAIN';
export interface Declaration {
  userId: Uuid;
  fullName: string;
  hasInterest: boolean;
  interestKind: 'DIRECT' | 'INDIRECT' | null;
  details: string | null;
  declaredAt: IsoInstant;
}
/** FULL: committee officers; MEMBER: other members (no one else's details); SUMMARY: CBM and others, counts only. */
export type DeclarationView = 'FULL' | 'MEMBER' | 'SUMMARY';
export interface DeclarationState {
  view: DeclarationView;
  declarations: Declaration[];
  /** Present members who declared nothing: no interest, by default. */
  presumedNone: { userId: Uuid; fullName: string }[];
  summary: { declared: number; withInterest: number; noInterest: number };
}
export type DecisionStatus = 'DRAFT' | 'VOTING' | 'ADOPTED' | 'NOT_ADOPTED' | 'ISSUED';
export interface DecisionSummary {
  id: Uuid;
  sessionId?: Uuid;
  sessionNumber?: string;
  itemType: ItemType;
  recommendationCode: string;
  recommendationText: string;
  status: DecisionStatus;
  issuedAt?: IsoInstant | null;
}
export interface Decision extends DecisionSummary {
  agendaItemId: Uuid;
  fileId: Uuid;
  recommendedBidderRef: string | null;
  contractValue: Decimal | null;
  currency: string | null;
  structuredOutcome: Record<string, unknown> | null;
  presentCount: number | null;
  eligibleVoters: number | null;
  requiredVotes: number | null;
  votesFor: number;
  votesAgainst: number;
  votesAbstained: number;
  /** When the vote closes by itself; it closes earlier once every eligible member has voted. */
  votingClosesAt?: IsoInstant | null;
  version: number;
}
export interface VoteRow {
  userId: Uuid;
  fullName: string;
  choice: VoteChoice;
  dissentReason: string | null;
  castAt: IsoInstant;
}
export interface Threshold {
  present: number;
  excluded: number;
  eligible: number;
  required: number;
  rule: string;
}
export interface DecisionState {
  /** FULL: Chairperson, Vice-Chairperson, Secretary; SUMMARY: other members, CBM and others, tally only. */
  view: 'FULL' | 'SUMMARY';
  decision: Decision | null;
  votes: VoteRow[];
  threshold: Threshold;
  myVote: VoteRow | null;
  canVote: boolean;
  /** Set when the file came from a request: its outcome goes to the requester, not the CBM. */
  requestId?: Uuid | null;
}
export interface DecisionDraft {
  recommendationCode: string;
  recommendationText: string;
  recommendedBidderRef?: string;
  contractValue?: string;
  currency?: string;
  structuredOutcome?: Record<string, unknown>;
}
export interface CbmResponse {
  id?: Uuid;
  decisionId: Uuid;
  response: 'APPROVED' | 'RETURNED_FOR_CORRECTION' | 'OTHER';
  reasons: string | null;
  respondedAt: IsoInstant;
  respondedByName?: string;
}
export interface PendingRecommendation {
  decisionId: Uuid;
  fileId: Uuid;
  fileNumber: string;
  title: string;
  itemType: ItemType;
  committeeCode: string;
  committeeName: string;
  sessionNumber: string;
  recommendationCode: string;
  recommendationText: string;
  issuedAt: IsoInstant;
  votesFor: number;
  votesAgainst: number;
  votesAbstained: number;
}

// ------------------------------------------------------------ evaluation
export type StageStatus = 'NOT_STARTED' | 'IN_PROGRESS' | 'COMPLETED';
export interface EvaluationStage {
  code: string;
  sequence: number;
  status: StageStatus;
  outcome: string | null;
  data: Record<string, unknown>;
  completedByName: string | null;
  completedAt: IsoInstant | null;
  /** Server-computed: what prevents starting/completing this stage. code is an i18n key. */
  blockers: { code: string; params: Record<string, unknown> }[];
  nextAction?: 'START' | 'COMPLETE' | 'NONE';
  version?: number;
}
export interface BidderResult {
  id: Uuid;
  stageCode: string;
  bidderRef: string;
  result: 'PASS' | 'FAIL';
  failedRequirement: string | null;
  failureReason: string | null;
  rank: number | null;
  recordedAt?: IsoInstant | null;
}
export interface AbnormalPriceCheck {
  id: Uuid;
  bidderRef: string;
  direction: 'ABNORMALLY_HIGH' | 'ABNORMALLY_LOW';
  requestRef: string | null;
  requestDate: IsoDate | null;
  explanationSummary: string | null;
  explanationDate: IsoDate | null;
  analysis: string | null;
  doubtLifted: boolean | null;
  decision: 'PENDING' | 'ACCEPTED' | 'REJECTED';
  decisionReasons: string | null;
  version: number;
}
export interface CureItem {
  code: string;
  label?: string;
  supplied?: boolean;
  suppliedOn?: IsoDate | null;
  note?: string | null;
}
export interface CureRequest {
  id: Uuid;
  bidderRef: string;
  outstandingItems: CureItem[];
  issuedOn: IsoDate;
  workingDays: number;
  deadline: IsoDate;
  suppliedSummary: string | null;
  suppliedOn: IsoDate | null;
  outcome: 'PENDING' | 'COMPLIED' | 'NOT_COMPLIED';
  outcomeNote: string | null;
  workingDaysRemaining?: number | null;
  overdue?: boolean;
  suppliedLate?: boolean;
  version: number;
}
export interface DueDiligence {
  id: Uuid;
  bidderRef: string;
  performedByName: string;
  performedOn: IsoDate;
  itemsVerified: string;
  result: 'CONFIRMED' | 'FALSE' | 'MATERIALLY_CONFUSING' | 'INCOMPLETE';
  disqualified: boolean;
  disqualificationGround: string | null;
  version: number;
}
export interface Clarification {
  id: Uuid;
  bidderRef: string;
  issuedOn: IsoDate;
  subject: string;
  responseReceivedOn: IsoDate | null;
  treatment: string | null;
  effect: 'PENDING' | 'CLARIFIED' | 'ATTEMPTED_ALTERATION';
  version: number;
}
export type BidValidityState = 'OK' | 'REQUEST_DUE_SOON' | 'REQUEST_OVERDUE' | 'EXPIRING' | 'EXPIRED' | 'NOT_SET';
export interface BidValidity {
  expiry: IsoDate | null;
  regulatorRequestDeadline: IsoDate | null;
  daysToRequestDeadline: number | null;
  daysToExpiry: number | null;
  state: BidValidityState;
}
export interface EvaluationView {
  evaluation: { id: Uuid; criteriaLockedAt: IsoInstant | null; criteriaDefectFindings: string | null; version: number } | null;
  criteriaLocked: boolean;
  stages: EvaluationStage[];
  bidderResults: BidderResult[];
  abnormalPriceChecks: AbnormalPriceCheck[];
  cureRequests: CureRequest[];
  dueDiligence: DueDiligence[];
  clarifications: Clarification[];
  bidValidity: BidValidity;
  config?: {
    preliminaryRequirements: string[];
    cureItems: string[];
    cureWorkingDays: number;
    allBidsGrounds: string[];
  };
  currentStage?: string | null;
}
export interface ChecklistItem {
  code: string;
  labelKey: string;
  answer: 'YES' | 'NO' | 'NOT_APPLICABLE' | null;
  note: string | null;
  answeredAt: IsoInstant | null;
  version: number | null;
}
export interface ChecklistView {
  /** The session that reviews the file: the one in progress, else the next planned one. */
  agenda: { sessionId: Uuid; sessionNumber: string; sessionStatus: 'PLANNED' | 'IN_PROGRESS'; scheduledAt: IsoInstant; agendaItemId: Uuid } | null;
  /** Answered only while the file is on the agenda of a session in progress. */
  editable: boolean;
  items: ChecklistItem[];
  summary: {
    total: number; answered: number; yes: number; no: number; notApplicable: number;
    complete: boolean; findings: number; suggestedOutcome: string | null;
  };
}
/** A server-computed warning or blocker; code is an i18n key (errors.<code>). */
export interface Issue {
  code: string;
  params: Record<string, unknown>;
}

// --------------------------------------------------------------- C and D
export interface AmendmentAssessment {
  currency: string;
  originalValue: Decimal;
  priorApprovedCumulative: Decimal;
  pendingOtherAmendments: Decimal;
  requestedValue: Decimal;
  resultingCumulative: Decimal;
  resultingPct: Decimal;
  ceilingPct: Decimal;
  warningPct: Decimal;
  absoluteCeiling: Decimal | null;
  level: 'OK' | 'APPROACHING' | 'EXCEEDED';
  qualitative: { answered: boolean; affectsSubstance: boolean | null; justification: string | null; passes: boolean | null };
  quantitative: { withinPct: boolean; withinAbsolute: boolean; passes: boolean };
  route: 'ENTITY' | 'ESCALATED';
  escalation: { applies: boolean; leadDays: number; completionDate: IsoDate; submitBy: IsoDate | null; daysRemaining: number | null; sufficient: boolean } | null;
  prompts?: { perfSecurityReviewRequired: boolean; keyPersonnelApplies: boolean };
  barred?: boolean;
  admissible?: boolean;
  preview?: boolean;
  warnings: Issue[];
}
export interface AmendmentRequest {
  id: Uuid;
  contractId: Uuid;
  currency: string;
  requestedValue: Decimal;
  description: string;
  affectsSubstance: boolean | null;
  substanceJustification: string | null;
  deliverablesChange: boolean | null;
  perfSecurityExtend: boolean | null;
  perfSecurityIncrease: boolean | null;
  keyPersonnelChange: boolean | null;
  replacementEqualOrBetter: boolean | null;
  status: string;
  version: number;
}
export interface ContractSummary {
  id: Uuid;
  contractRef: string;
  title: string;
  currency: string;
  originalValue: Decimal;
  originalCompletionDate: IsoDate;
  currentCompletionDate: IsoDate;
  procurementType: ProcurementType;
}
export interface AmendmentView {
  request: AmendmentRequest | null;
  assessment: AmendmentAssessment | null;
  contract?: ContractSummary;
  frozen?: boolean;
  frozenAt?: string | null;
  otherAmendments?: { fileId: Uuid; fileNumber: string | null; status: string; requestedValue: Decimal; approvedValue: Decimal | null }[];
}
export interface ExtensionAssessment {
  receivedBeforeCompletion: boolean;
  ground: { code: string; bidderFault: boolean } | null;
  bidderFault: boolean;
  penaltiesPrompt: boolean;
  reasoningRequired: boolean;
  costClaim: boolean;
  linkedAmendmentFileId: Uuid | null;
  forceMajeure: { days: number; autoCancelDays: number; daysUntilAutoCancel: number; exceeded: boolean; ongoing: boolean } | null;
  extensionDays: number;
  warnings: Issue[];
  blockers: Issue[];
  readyForRecommendation: boolean;
}
export interface ExtensionRequest {
  id: Uuid;
  contractId: Uuid;
  completionDateBefore: IsoDate;
  requestedCompletionDate: IsoDate;
  groundCode: string;
  groundDetails: string;
  requestReceivedOn: IsoDate;
  receivedBeforeCompletion: boolean | null;
  penaltiesConsidered: boolean | null;
  bidderFaultReasoning: string | null;
  hasCostClaim: boolean;
  linkedAmendmentFileId: Uuid | null;
  forceMajeureStart: IsoDate | null;
  forceMajeureEnd: IsoDate | null;
  status: string;
  version: number;
}
export interface ExtensionView {
  request: ExtensionRequest | null;
  /** Number of the project staff request the extension came from: its date, ground and details are read-only. */
  fromRequest?: string | null;
  assessment: ExtensionAssessment | null;
  contract?: ContractSummary;
  grounds?: { code: string; bidderFault: boolean }[];
}

// --------------------------------------------------------------- minutes
export interface MinutesSection {
  heading?: string;
  [key: string]: unknown;
}
export interface Minutes {
  id: Uuid;
  sessionId: Uuid;
  status: 'DRAFT' | 'IN_REVIEW' | 'FINAL';
  content: { sections?: MinutesSection[]; [key: string]: unknown };
  secretaryNotes: string | null;
  generatedAt: IsoInstant;
  finalisedAt: IsoInstant | null;
  version: number;
}
export interface MinutesView {
  minutes: Minutes | null;
  canAcknowledge?: boolean;
  acknowledgements: { userId: Uuid; fullName: string; acknowledgedAt: IsoInstant; comment: string | null }[];
  pendingAcknowledgements: { userId: Uuid; fullName: string }[];
}

// ---------------------------------------------------------- notification
export interface NotificationRow {
  id: Uuid;
  kind: string;
  title: string;
  body: string;
  link: string;
  createdAt: IsoInstant;
  readAt: IsoInstant | null;
}

// ------------------------------------------------------------ dashboards
export type Dashboard = Record<string, unknown>;

// ------------------------------------------------------------- requests
export type RequestStatus = 'DRAFT' | 'SUBMITTED' | 'ACCEPTED' | 'RETURNED' | 'WITHDRAWN';
export interface RequestRow {
  id: Uuid;
  requestNumber: string;
  itemType: ItemType;
  title: string;
  status: RequestStatus;
  contractRef: string | null;
  tenderRef: string | null;
  submittedAt: IsoInstant | null;
  decidedAt: IsoInstant | null;
  createdAt: IsoInstant;
  requesterName: string;
  /** The tender committee the requester addressed it to. */
  committeeId: Uuid | null;
  committeeCode: string | null;
  committeeName: string | null;
  documentCount: number;
  fileNumber: string | null;
  fileStage: string | null;
  nextSessionNumber: string | null;
  nextSessionAt: IsoInstant | null;
  /** The latest message between the committee and the requester, if any. */
  lastMessageKind: RequestMessageKind | null;
}
/** A review document of a file (ToR, specifications …). */
export interface FileDocumentRow {
  id: Uuid;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  uploadedAt: IsoInstant;
  uploadedByName: string | null;
}
export interface RequestDocumentRow {
  id: Uuid;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  uploadedAt: IsoInstant;
  /** Set when added in answer to the committee's ask. */
  messageId?: Uuid | null;
}
export type RequestMessageKind = 'DECISION' | 'APPROVED' | 'NOT_APPROVED' | 'CLARIFICATION_NEEDED' | 'DOCUMENTS_NEEDED' | 'ANSWER'
  | 'REPLY' | 'QUESTION' | 'ACCEPTED';
export interface RequestMessageRow {
  id: Uuid;
  kind: RequestMessageKind;
  message: string | null;
  createdAt: IsoInstant;
  authorName: string;
  fromRequester: boolean;
  /** DECISION: the committee's issued decision that was sent. */
  decision?: RequestDecision;
  /** DECISION: the signed minutes of the session sent with it. */
  minutes?: SignedMinutesRow | null;
}
/** Signed minutes of the session that took a decision, attached by an officer. */
export interface SignedMinutesRow {
  id: Uuid;
  fileName: string;
  sizeBytes: number;
  uploadedAt: IsoInstant;
  uploadedByName?: string;
  /** UPLOADED by an officer, or GENERATED by the system from the decision. */
  source?: 'UPLOADED' | 'GENERATED';
}
/** An issued committee decision as the requester is told of it. */
export interface RequestDecision {
  itemType: ItemType;
  recommendationCode: string;
  recommendationText: string;
  votesFor: number;
  votesAgainst: number;
  votesAbstained: number;
  issuedAt: IsoInstant | null;
  sessionNumber: string | null;
  sessionAt: IsoInstant | null;
}
/** Whose turn it is once the request is a file. */
export type RequestTurn = 'COMMITTEE' | 'REQUESTER_REPLY' | 'REQUESTER_DECISION' | 'OFFICER_ANSWER' | 'DONE';
export interface RequestExchange {
  state: RequestTurn;
  lastKind: RequestMessageKind | null;
  openAskId: Uuid | null;
  recommendationIssued: boolean;
  /** The file's latest issued decision, the one sent to the requester. */
  issuedDecision: RequestDecision | null;
  /** Reviewers: whether the system can generate the minutes of recommendation for this kind of item. */
  canGenerateMinutes: boolean;
  /** Reviewers: the signed minutes attached for that decision, not sent yet. */
  pendingMinutes: SignedMinutesRow | null;
}
export interface RequestDetail {
  id: Uuid;
  /** False for types (ToR review) that may be submitted without supporting documents. */
  documentsRequired: boolean;
  requestNumber: string;
  itemType: ItemType;
  title: string;
  description: string;
  contractRef: string | null;
  /** The contract chosen from the consultant's agency; null on older requests that typed a reference. */
  contractId: Uuid | null;
  tenderRef: string | null;
  requestedCompletionDate: IsoDate | null;
  extensionGround: string | null;
  extensionGroundOther: string | null;
  /** The contract's current completion date, for an extension. */
  contractCompletionDate: IsoDate | null;
  status: RequestStatus;
  declaredAt: IsoInstant | null;
  submittedAt: IsoInstant | null;
  decidedAt: IsoInstant | null;
  decisionNote: string | null;
  createdAt: IsoInstant;
  version: number;
  requesterName: string;
  requesterEmail: string;
  requesterJobTitle: string | null;
  decidedByName: string | null;
  committeeId: Uuid | null;
  committeeCode: string | null;
  committeeName: string | null;
  mine: boolean;
  documents: RequestDocumentRow[];
  file: {
    id: Uuid; fileNumber: string; stage: string; closedAt: IsoInstant | null; committeeCode: string; committeeName: string;
    nextSession: { sessionNumber: string; scheduledAt: IsoInstant } | null;
  } | null;
  messages: RequestMessageRow[];
  exchange: RequestExchange | null;
}
export interface RequestInput {
  itemType: ItemType;
  title: string;
  description: string;
  /** One of the contracts of the consultant's financing agency; needed for an amendment or extension. */
  contractId?: Uuid | null;
  tenderRef?: string;
  /** The tender committee to respond to the request; needed to submit. */
  committeeId?: Uuid;
  /** Extension (D): the new completion date asked for, after the contract's current one. */
  requestedCompletionDate?: IsoDate | null;
  /** Extension (D): one of the configured grounds; the description gives its details. */
  extensionGround?: string | null;
  /** Extension (D) with the ground OTHER: the ground in a few words. */
  extensionGroundOther?: string | null;
  version?: number;
}
/** An active tender committee a requester may address a request to. */
export interface RequestCommittee { id: Uuid; code: string; name: string; chairpersonName: string | null }
export interface FileRequestSummary {
  id: Uuid;
  requestNumber: string;
  requesterName: string;
  submittedAt: IsoInstant;
  description: string;
  documents: RequestDocumentRow[];
  /** Signed minutes of the decisions: sent with a decision (sentAt), or attached and waiting. */
  signedMinutes: (SignedMinutesRow & { sentAt: IsoInstant | null; sessionNumber: string | null })[];
}
