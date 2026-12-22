import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-app.js';
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signInWithRedirect,
  getRedirectResult,
  signOut as fbSignOut,
  onAuthStateChanged,
} from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-auth.js';
import {
  initializeFirestore,
  getFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
  collection,
  doc,
  setDoc,
  onSnapshot,
} from 'https://www.gstatic.com/firebasejs/11.6.1/firebase-firestore.js';

export const FIREBASE_CONFIG = {
  apiKey: 'AIzaSyA8VhNrKE2mSxr7PfOqC7rsSTbtOEZKLRs',
  authDomain: 'sahltasks.firebaseapp.com',
  projectId: 'sahltasks',
  storageBucket: 'sahltasks.firebasestorage.app',
  messagingSenderId: '408741810351',
  appId: '1:408741810351:web:b6a37b603223cf9f7e445a',
};

export const COLLECTIONS = {
  USERS: 'users',
  TASKS: 'tasks',
  HABITS: 'habits',
  HABIT_LOGS: 'habit_logs',
};

export const app = initializeApp(FIREBASE_CONFIG);
export const auth = getAuth(app);

let firestoreInstance;
try {
  firestoreInstance = initializeFirestore(app, {
    localCache: persistentLocalCache({
      tabManager: persistentMultipleTabManager(),
    }),
  });
} catch {
  try {
    firestoreInstance = initializeFirestore(app, {
      localCache: persistentLocalCache(),
    });
  } catch {
    firestoreInstance = getFirestore(app);
  }
}

export const db = firestoreInstance;

const googleProvider = new GoogleAuthProvider();
googleProvider.setCustomParameters({ prompt: 'select_account' });

const REDIRECT_FALLBACK_CODES = new Set([
  'auth/popup-blocked',
  'auth/operation-not-supported-in-this-environment',
  'auth/cancelled-popup-request',
]);

const REDIRECT_FLAG = 'sahl_auth_redirect';

export async function signInWithGoogle() {
  try {
    return await signInWithPopup(auth, googleProvider);
  } catch (err) {
    const code = err?.code || '';
    if (REDIRECT_FALLBACK_CODES.has(code)) {
      try {
        sessionStorage.setItem(REDIRECT_FLAG, '1');
      } catch {
        // ignore storage errors
      }
      await signInWithRedirect(auth, googleProvider);
      return null;
    }
    throw err;
  }
}

export async function consumeRedirectResult() {
  let pending = false;
  try {
    pending = sessionStorage.getItem(REDIRECT_FLAG) === '1';
    if (pending) sessionStorage.removeItem(REDIRECT_FLAG);
  } catch {
    pending = false;
  }
  if (!pending) return null;
  try {
    return await getRedirectResult(auth);
  } catch (err) {
    console.warn('[SahlTasks] Redirect auth error:', err);
    return null;
  }
}

export async function signOutUser() {
  await fbSignOut(auth);
}

export function subscribeAuth(callback) {
  return onAuthStateChanged(auth, callback);
}

export function userCollectionRef(uid, subcollection) {
  return collection(db, COLLECTIONS.USERS, uid, subcollection);
}

export function userDocRef(uid, subcollection, docId) {
  return doc(db, COLLECTIONS.USERS, uid, subcollection, docId);
}

export function subscribeUserCollection(uid, subcollection, onData, onError) {
  const ref = userCollectionRef(uid, subcollection);
  return onSnapshot(
    ref,
    { includeMetadataChanges: true },
    (snapshot) => {
      const items = [];
      snapshot.forEach((d) => {
        items.push({ docId: d.id, data: d.data() });
      });
      onData(items, {
        fromCache: snapshot.metadata.fromCache,
        hasPendingWrites: snapshot.metadata.hasPendingWrites,
      });
    },
    (error) => {
      if (onError) onError(error);
    },
  );
}

export async function upsertUserDoc(uid, subcollection, docId, payload) {
  const ref = userDocRef(uid, subcollection, docId);
  await setDoc(ref, payload, { merge: true });
}
