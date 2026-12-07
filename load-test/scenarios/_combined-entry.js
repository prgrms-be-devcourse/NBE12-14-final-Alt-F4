// combined.js가 가장 먼저 import한다. 흐름 모듈(auth.js 등)이 import될 때 부르는 assertEnv()보다 먼저 돌아
// "combined가 진입 스크립트"라고 표시한다 (운영 load 계획은 combined에서만 받는다. 단독 흐름 스크립트는 이 표시가 없다)
import { markCombinedEntry } from '../config/env.js';

markCombinedEntry();
