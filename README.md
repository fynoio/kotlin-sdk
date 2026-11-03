## Overview

![Fyno: Fire your notifications](https://fynodev.s3.ap-south-1.amazonaws.com/others/Fyno_Banner.jpeg)
Fyno Android SDK allows you to track your notification delivery

<div style="display: flex;gap:10px"><img src="https://app.dev.fyno.io/images/fyno-logo.svg" width="50"><h1> Fyno - Android Push Notification Plugin</h1></div>

Fyno Android SDK handles push amplification, notification customization, and tracks your notification delivery

## 1. Prerequisites

### 1.1 Firebase Setup:

    Setup Firebase and create application in Firebase Console. Please refer [FCM Documentation](https://docs.fyno.io/docs/push-fcm) for more details

### 2. Configuration

    Configure Fyno Push provider in [Fyno App](https://app.fyno.io/integrations)

## 2. Installation

### Step 1: Add maven { url 'https://jitpack.io' } repository to your root build gradle.

```kotlin
// place the below snippet in your project gradle file
allprojects {
    repositories {
        ...
        maven { url 'https://jitpack.io' }
    }
}
```

### Step 2: Add Android dependencies inside app build gradle

Add following line inside dependencies {} in app build gradle

```kotlin
implementation 'io.fyno.kotlin-sdk:1.0.0'
```

<sup>[check the latest version here](https://jitpack.io/#fynoio/kotlin-sdk)</sup>

## 3. Initilization

### Step 1: To integrate Fyno Andreoid SDK initilize Fyno SDK in MainActivity/MainApplication inside `onCreate` method

```kotlin
class MyApplication : Application() {

    override fun onCreate() {
        ...
        FynoSdk.initialize(context, workspace_id, api_key)
        super.onCreate()
    }
}
//Initilize
FynoSdk.initialize(context, Workspace_Id, Api_Key)

//Register for push
FynoSdk.registerPush()

//Identify user on login
FynoSdk.identify("Distinct_Id")
```

> **_NOTE:_** You can also use individual SDK's for communication with Fyno. Refer below section to know more

### On-prem / custom base URL

Set the root of your Fyno API (https only, including its path) as manifest meta-data; no code change needed:

```xml
<application>
    <meta-data android:name="io.fyno.sdk.BASE_URL" android:value="https://fyno.corp.example/v2" />
</application>
```

Without it the SDK uses `https://api.fyno.io/v2`.

Auth headers are sent only to this host. It is stored on the device, so queued requests keep using it after a restart.

### Requests are never lost

Every request is written to SQLite before it is sent and removed only once Fyno accepts it (or rejects it permanently with a 4xx other than 408/429). Offline or crashed requests are retried on reconnect and by WorkManager. `FynoSdk.pendingRequestCount(context)` shows what is still queued.

### Apps with their own FirebaseMessagingService

Fyno's service competes with yours for `MESSAGING_EVENT`. Keep yours and forward to Fyno:

```kotlin
override fun onNewToken(token: String) { FynoSdk.onNewToken(this, token); /* yours */ }
override fun onMessageReceived(msg: RemoteMessage) {
    if (!FynoSdk.onMessageReceived(this, msg)) { /* not a Fyno message: handle it yourself */ }
}
```

### Sample app

`app/` exercises every call. Add your `google-services.json` to `app/` for push, then `./gradlew :app:installDebug`.

## Fyno Core

Fyno Core initilizes the context between your andriod application and Fyno, This has all the required configurations needed for FynoSDK, FynoPush, FynoCallbacks to work and helps with profiling the users

### Adding Dependencies

Add following line inside dependencies {...} in app build gradle

```kotlin
dependencies{
    ...
    implementation 'io.fyno.kotlin-sdk:core:1.0.0'
}
```

### Initilization

Fyno Core SDK is responsible for initilize the context to save Fyno configurations and user profiling.
<br/> 1. To initilize Fyno sdk you have to call `FynoCore.initilize(this, "WSID", "APIKEY")`
<br/> 2. On user login to create a user profile call `FynoUser.identify("Distinct_Id")

## Fyno Push

Fyno push handles incoming push notification from fyno and renders the customized push message with diffrent templates as configured in Fyno platform, and also this library takes care of push amplification if enabled.

### Adding Dependencies

Add following line inside dependencies {} in app build gradle

```kotlin
dependencies{
    ...
    implementation 'io.fyno.kotlin-sdk:pushlibrary:1.0.0'
}
```

Download the google-services.json from Firebase console and place it in the root folder as per [FCM Documentations](https://firebase.google.com/docs/android/setup)

### Initilization

Fyno Push SDK is responsible for handling push rendering and push amplification.
<br/> 1. To initilize Fyno Push you are required to use `FynoCore` you have to call `FynoCore.initilize(this, "WSID", "APIKEY")`
<br/> 2. To initilize push call `FynoPush.registerPush` method

```
//register push
FynoPush().registerPush()
```

## Fyno Callback

If you have your custom implementation of any push provider and do not want to use FynoSDK/FynoPush library then you can use this library to notify message delivery to Fyno. This library provides a method to update the stauts which needs to be called on respective provider's handler methods with the message Status

### Adding Dependencies

Add following line inside dependencies {} in app build gradle

```kotlin
dependencies{
    ...
    implementation 'io.fyno.kotlin-sdk:callback:1.0.0'
}
```

### Initilization

Fyno Push SDK is responsible for sending push callbacks to Fyno by calling `FynoCallback.updateStatus` method.

above method required 2 required parameters and 1 optional parameter
`callback_url - Required parameter - You can get the callback_url from the notification additional payload if the notification triggered from Fyno.`
`status - Required parameter - Status of the push notification to be notified to Fyno.`

```
//register push
FynoPush().registerPush()
```

## Release testing

Run `./scripts/run-release-tests.sh` before every release. It runs, in order:

1. **Unit suite** (`-Psuite=unit`): endpoint building, retry classification, backoff, SQLite queue behavior.
2. **E2E suite** (`-Psuite=e2e`, tests in `*.e2e.*` packages): the real SDK against a local HTTPS server. Covers init, identify/merge, outages, 429 retry, permanent 4xx drop, auth headers only to the configured host, https-only base URL, and callbacks before init.
3. **Release builds** of core, callback, push and sdk, plus the sample app.

It needs JDK 17 (it finds one automatically on macOS). Push rendering and a real device or FCM are not covered.
