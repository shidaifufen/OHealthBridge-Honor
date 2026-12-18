package dev.ohealth.watchlocal;
final class CompanionCallState {
 static final String CALL_ID="call_id", CALL_EXPIRES="call_expires";
 static final String ANSWER_INTENT="answer_intent", DECLINE_INTENT="decline_intent";
 static final String TELECOM_RESULT="telecom_result", TELECOM_OWNER="telecom_owner";
 static final String ACTION_CONTROL="dev.ohealth.bridge.WECHAT_CALL_CONTROL";
 static final int TELECOM_READY=1, TELECOM_FAILED=-1;
 private CompanionCallState(){}
}
